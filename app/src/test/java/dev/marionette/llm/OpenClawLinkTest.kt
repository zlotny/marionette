package dev.marionette.llm

import com.google.crypto.tink.subtle.Ed25519Verify
import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.string
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class OpenClawLinkTest {
    @Test
    fun socketUrlFollowsScheme() {
        assertEquals("wss://claw.example.com", OpenClawLink.socketUrl("https://claw.example.com/v1"))
        assertEquals("ws://192.168.1.20:18789", OpenClawLink.socketUrl("http://192.168.1.20:18789/v1"))
    }

    @Test
    fun sessionKeyMatchesHttpUser() {
        assertEquals("openai-user:marionette-abc", OpenClawLink.sessionKey("marionette-abc"))
    }

    @Test
    fun signaturePayloadIsV3() {
        assertEquals(
            "v3|dev|cli|cli|operator|operator.read|42|tok|nonce|android|",
            OpenClawLink.signaturePayload("dev", 42, "tok", "nonce"),
        )
    }

    @Test
    fun signaturePayloadJoinsScopesWithComma() {
        assertEquals(
            "v3|dev|cli|cli|operator|operator.read,operator.write|42|tok|nonce|android|",
            OpenClawLink.signaturePayload("dev", 42, "tok", "nonce", OpenClawLink.PAIR_SCOPES),
        )
    }

    @Test
    fun modelsParseRefsAndThinking() {
        val frame = parseObject(
            """{"type":"res","ok":true,"payload":{"models":[
            {"id":"claude-haiku-5-5","name":"Claude Haiku 5.5","provider":"anthropic","reasoning":true,"available":true,"thinkingLevels":[{"id":"off"},{"id":"minimal"},{"id":"low"},{"id":"high"}]},
            {"id":"nova-lite-v1","name":"Nova Lite","provider":"openrouter","reasoning":false,"available":true},
            {"id":"gone","provider":"x","available":false}]}}""",
        )
        val models = OpenClawLink.models(frame)
        assertEquals(listOf("anthropic/claude-haiku-5-5", "openrouter/nova-lite-v1"), models.map { it.ref })
        assertEquals(listOf(Thinking.OFF, Thinking.LOW, Thinking.HIGH), models[0].thinking)
        assertEquals(listOf(Thinking.OFF), models[1].thinking)
    }

    @Test
    fun thinkingPatchTargetsSessionAndClears() {
        val set = OpenClawLink.thinkingPatch("marionette-abc", "marionette", Thinking.LOW)
        assertEquals("openai-user:marionette-abc", set.string("key"))
        assertEquals("marionette", set.string("agentId"))
        assertEquals("low", set.string("thinkingLevel"))
        assertEquals("null", OpenClawLink.thinkingPatch("u", null, null)["thinkingLevel"].toString())
    }

    @Test
    fun identityRoundTripsAndSigns() {
        val identity = DeviceIdentity.create()
        val restored = DeviceIdentity.parse(identity.serialize())!!
        assertEquals(identity.id, restored.id)
        assertEquals(64, identity.id.length)
        val signature = Base64.getUrlDecoder().decode(restored.sign("hello"))
        Ed25519Verify(Base64.getUrlDecoder().decode(identity.publicKeyText)).verify(signature, "hello".toByteArray())
    }

    @Test
    fun connectSendsPasswordUntilPaired() {
        val identity = DeviceIdentity.create()
        val first = OpenClawLink.connectParams(identity, "n", 1, "secret", "")
        assertEquals("secret", first["auth"].obj()?.string("password"))
        assertNull(first["auth"].obj()?.string("token"))
        val later = OpenClawLink.connectParams(identity, "n", 1, "secret", "device-token")
        assertEquals("device-token", later["auth"].obj()?.string("token"))
        assertNull(later["auth"].obj()?.string("password"))
        assertEquals(identity.id, later["device"].obj()?.string("id"))
    }

    @Test
    fun connectResultClassifies() {
        val paired = OpenClawLink.connectResult(parseObject("""{"type":"res","id":"1","ok":true,"payload":{"type":"hello-ok","auth":{"deviceToken":"new"}}}"""), "old")
        assertEquals(LinkResult.Paired("new"), paired)
        val kept = OpenClawLink.connectResult(parseObject("""{"type":"res","id":"1","ok":true,"payload":{"type":"hello-ok","auth":{}}}"""), "old")
        assertEquals(LinkResult.Paired("old"), kept)
        val pending = OpenClawLink.connectResult(
            parseObject("""{"type":"res","id":"1","ok":false,"error":{"code":"NOT_PAIRED","message":"pairing required","details":{"code":"PAIRING_REQUIRED","requestId":"req-1"}}}"""),
            "",
        )
        assertEquals(LinkResult.PairingRequired("req-1"), pending)
        val failed = OpenClawLink.connectResult(parseObject("""{"type":"res","id":"1","ok":false,"error":{"code":"UNAUTHORIZED","message":"bad secret"}}"""), "")
        assertEquals(LinkResult.Failed("bad secret"), failed)
        val outdated = OpenClawLink.connectResult(
            parseObject("""{"type":"res","id":"1","ok":false,"error":{"code":"INVALID_REQUEST","message":"unauthorized: device token scope mismatch","details":{"code":"AUTH_SCOPE_MISMATCH"}}}"""),
            "old",
        )
        assertEquals(LinkResult.TokenOutdated, outdated)
    }

    @Test
    fun onlyFinishedPreamblesAreProgress() {
        fun frame(stream: String, kind: String, phase: String) = parseObject(
            """{"type":"event","event":"agent","payload":{"stream":"$stream","data":{"kind":"$kind","phase":"$phase","progressText":" Busco gasolineras. "}}}""",
        )
        assertEquals("Busco gasolineras.", (OpenClawLink.event(frame("item", "preamble", "end")) as LinkEvent.Progress).text)
        assertNull(OpenClawLink.event(frame("item", "preamble", "update")))
        assertNull(OpenClawLink.event(frame("item", "tool", "end")))
        assertNull(OpenClawLink.event(frame("assistant", "preamble", "end")))
    }

    @Test
    fun agentToolItemsBecomeToolEvents() {
        val start = parseObject(
            """{"type":"event","event":"agent","payload":{"stream":"item","data":{"toolCallId":"t1","name":"web_search","kind":"tool","phase":"start","title":"Web Search for \"GP\"","meta":"for \"GP\"","status":"running"}}}""",
        )
        assertEquals(LinkEvent.Tool("t1", "web_search", "GP", done = false, failed = false), OpenClawLink.event(start))
        val end = parseObject(
            """{"type":"event","event":"agent","payload":{"stream":"item","data":{"toolCallId":"t1","name":"web_search","kind":"tool","phase":"end","title":"Web Search","status":"failed"}}}""",
        )
        assertEquals(LinkEvent.Tool("t1", "web_search", "Web Search", done = true, failed = true), OpenClawLink.event(end))
    }

    @Test
    fun backgroundReplyTakesVisibleEndOfInternalRun() {
        val frame = parseObject(
            """{"type":"event","event":"agent","payload":{"runId":"885e680e-95aa-4919-ab83-c187adaf1d83","sessionKey":"agent:marionette:openai-user:marionette-abc","stream":"lifecycle",
            "data":{"phase":"end","aborted":false,"endedAt":1797432995795,"terminalReply":{"disposition":"visible","text":"Terminó sin errores."}},"ts":1797432995795}}""",
        )
        val reply = OpenClawLink.backgroundReply(frame)!!
        assertEquals("885e680e-95aa-4919-ab83-c187adaf1d83", reply.runId)
        assertEquals("Terminó sin errores.", reply.text)
        assertEquals("marionette-abc", reply.user)
        assertEquals(1797432995795, reply.at)
    }

    @Test
    fun backgroundReplySkipsHttpRunsAndSilentReplies() {
        fun frame(runId: String, disposition: String) = parseObject(
            """{"type":"event","event":"agent","payload":{"runId":"$runId","sessionKey":"agent:m:openai-user:u","stream":"lifecycle",
            "data":{"phase":"end","terminalReply":{"disposition":"$disposition","text":"lanzado"}}}}""",
        )
        assertNull(OpenClawLink.backgroundReply(frame("chatcmpl_6e98a3b3", "visible")))
        assertNull(OpenClawLink.backgroundReply(frame("885e680e", "silent")))
    }

    @Test
    fun historyRepliesKeepLastTextOfEachInternalRun() {
        val frame = parseObject(
            """{"type":"res","ok":true,"payload":{"messages":[
            {"role":"user","content":"Prueba","__openclaw":{"id":"1"}},
            {"role":"assistant","content":[{"type":"text","text":"lanzado"}],"timestamp":1,"__openclaw":{"runId":"chatcmpl_6e98"}},
            {"role":"assistant","content":[{"type":"thinking","thinking":"x"},{"type":"text","text":"Busco"}],"timestamp":2,"__openclaw":{"runId":"885e"}},
            {"role":"assistant","content":[{"type":"text","text":"Terminó."}],"timestamp":3,"__openclaw":{"runId":"885e"}}]}}""",
        )
        val replies = OpenClawLink.historyReplies(frame, "agent:m:openai-user:u")
        assertEquals(1, replies.size)
        assertEquals("Terminó.", replies[0].text)
        assertEquals(3L, replies[0].at)
    }

    @Test
    fun yieldNoticeReadsTheAcknowledgmentOfTheRun() {
        val frame = parseObject(
            """{"type":"res","ok":true,"payload":{"messages":[
            {"role":"assistant","content":[{"type":"toolCall","name":"sessions_yield","arguments":{"acknowledgment":"Antiguo"}}],"__openclaw":{"runId":"chatcmpl_1"}},
            {"role":"assistant","content":[{"type":"toolCall","name":"sessions_spawn","arguments":{"task":"x"}}],"__openclaw":{"runId":"chatcmpl_2"}},
            {"role":"assistant","content":[{"type":"toolCall","name":"sessions_yield","arguments":{"acknowledgment":"Lo dejo en marcha."}}],"__openclaw":{"runId":"chatcmpl_2"}}]}}""",
        )
        assertEquals("Lo dejo en marcha.", OpenClawLink.yieldNotice(frame, "chatcmpl_2"))
        assertNull(OpenClawLink.yieldNotice(frame, "chatcmpl_3"))
    }

    @Test
    fun toolEventsCarryArgumentsAndResult() {
        fun frame(session: String, data: String) = parseObject("""{"type":"event","event":"session.tool","payload":{"sessionKey":"$session","stream":"tool","data":$data}}""")
        val key = OpenClawLink.sessionKey("u")
        val start = OpenClawLink.event(frame("agent:main:$key", """{"phase":"start","name":"exec","toolCallId":"c1","args":{"command":"df -h"}}"""), key) as LinkEvent.ToolData
        assertEquals("df -h", start.args?.string("command"))
        assertNull(start.result)
        val end = OpenClawLink.event(frame("agent:main:$key", """{"phase":"result","name":"exec","toolCallId":"c1","result":{"content":[{"type":"text","text":"78%"}]}}"""), key) as LinkEvent.ToolData
        assertEquals("78%", end.result)
        assertNull(OpenClawLink.event(frame("agent:main:other", """{"phase":"start","toolCallId":"c1","args":{"command":"x"}}"""), key))
    }

    @Test
    fun finishedCommandsCarryTheirExitCode() {
        fun code(data: String) = (OpenClawLink.event(parseObject("""{"type":"event","event":"session.tool","payload":{"stream":"tool","data":$data}}""")) as LinkEvent.ToolData).exitCode
        fun result(details: String, error: Boolean = false) = """{"phase":"result","name":"exec","toolCallId":"c1","isError":$error,"result":{"content":[{"type":"text","text":"x"}],"details":$details}}"""
        assertEquals(1, code(result("""{"status":"completed","exitCode":1}""")))
        assertNull(code(result("""{"status":"completed","exitCode":0}""")))
        assertNull(code(result("""{"status":"failed","exitCode":127}""")))
        assertNull(code(result("""{"status":"completed","exitCode":1}""", error = true)))
    }

    @Test
    fun agentListGivesTheDefaultModel() {
        val frame = parseObject("""{"ok":true,"payload":{"defaultId":"main","agents":[
            {"id":"main","model":{"primary":"anthropic/claude-opus-5-6"},"thinkingDefault":"high"},{"id":"other","model":{"primary":"openai/gpt"}},{"id":"bare"}]}}""")
        assertEquals(AgentDefault("anthropic/claude-opus-5-6", "high"), OpenClawLink.agentDefault(frame, null))
        assertEquals(AgentDefault("openai/gpt"), OpenClawLink.agentDefault(frame, "other"))
        assertNull(OpenClawLink.agentDefault(frame, "bare"))
    }

    @Test
    fun agentModelsResolveTheDefault() {
        val models = AgentModels("s", AgentDefault("a/one", "high"), listOf(GatewayModel("a/one", "One", emptyList(), "low"), GatewayModel("a/two", "Two", emptyList(), "medium")))
        assertEquals("a/one", models.resolve(""))
        assertEquals("high", models.thinkingFor(""))
        assertEquals("high", models.thinkingFor("a/one"))
        assertEquals("medium", models.thinkingFor("a/two"))
        assertEquals("", AgentModels().thinkingFor(""))
        assertEquals("Opus 5.6", AgentModels.shortName("Claude Opus 5.6"))
        assertEquals("Opus Latest", AgentModels.shortName("Anthropic: Claude Opus Latest"))
    }
}
