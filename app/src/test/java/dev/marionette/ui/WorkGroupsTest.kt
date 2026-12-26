package dev.marionette.ui

import dev.marionette.agent.Note
import dev.marionette.agent.StepStatus
import dev.marionette.agent.ToolStep
import dev.marionette.agent.withNote
import dev.marionette.ui.home.workGroups
import dev.marionette.ui.home.workMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkGroupsTest {
    private fun step(id: String, status: StepStatus = StepStatus.DONE, tool: String = "exec", at: Long = 0, millis: Long? = null) = ToolStep(id, tool, id, status, at = at, millis = millis)

    @Test
    fun aNoteStartsAGroup() {
        val groups = workGroups(listOf(step("a"), step("b"), Note("n"), step("c")))
        assertEquals(listOf(listOf("a", "b"), listOf("c")), groups.map { g -> g.tools.map { it.callId } })
        assertEquals(listOf(null, "n"), groups.map { it.note?.text })
    }

    @Test
    fun cardsStayOutUnlessTheyFail() {
        assertEquals(emptyList<Any>(), workGroups(listOf(step("a", tool = "show_recipe"), step("b", tool = "suggest_replies"))))
        assertEquals(1, workGroups(listOf(step("a", StepStatus.FAILED, "show_recipe"))).single().tools.size)
    }

    @Test
    fun aNoteGoesBeforeTheToolsItAnnounces() {
        val steps = listOf(step("a"), step("b", StepStatus.RUNNING), step("c", StepStatus.RUNNING))
        assertEquals(listOf("a", "n", "b", "c"), steps.withNote("n").map { (it as? Note)?.text ?: (it as ToolStep).callId })
        assertEquals(listOf("a", "n"), listOf(step("a")).withNote("n").map { (it as? Note)?.text ?: (it as ToolStep).callId })
    }

    @Test
    fun timeRunsToTheLastToolEnd() {
        assertEquals(700L, workMillis(listOf(step("a", at = 100, millis = 700), step("b", at = 200, millis = 100)), 100))
        assertNull(workMillis(listOf(step("a")), 0))
    }

    @Test
    fun aFinishedCommandWithAnExitCodeIsNotAFailure() {
        assertEquals(StepStatus.DONE, step("a", StepStatus.RUNNING).ended(StepStatus.RUNNING, 1).ended(StepStatus.FAILED).status)
        assertEquals(StepStatus.DONE, step("a", StepStatus.RUNNING).ended(StepStatus.FAILED).ended(StepStatus.FAILED, 1).status)
        assertEquals(StepStatus.FAILED, step("a", StepStatus.RUNNING).ended(StepStatus.FAILED).status)
    }
}
