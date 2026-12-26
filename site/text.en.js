const TEXT = {
  hi: { morning: "Good morning", afternoon: "Good afternoon", night: "Good evening" },
  part: {
    stt: {
      name: "Hear",
      android: "Android’s recognizer, offline",
      parakeet: "Parakeet, offline",
      cloud: "It gets the audio of your request",
    },
    llm: {
      name: "Think",
      provider: "OpenAI, Anthropic, Gemini or OpenRouter. It gets the text",
      claw: "OpenClaw. It remembers, learns and works in the background",
      lan: "Ollama, LM Studio or similar. It gets the text",
    },
    tts: {
      name: "Speak",
      android: "The voice your phone already has",
      phonon: "Phonon, offline",
      cloud: "It gets the text of the reply",
    },
  },
  and: " and ",
  out: {
    audio: "the audio of your request",
    provider: "your request, as text, to your provider",
    claw: "your request, as text, to your server, and from there to the model it uses",
    lan: "your request, as text, to a computer on your network",
    reply: "the text of the reply",
    voiceStays: " Your voice stays on the phone.",
  },
  need: {
    provider: "A key from the provider",
    claw: "A server with OpenClaw",
    lan: "A computer on your network with a model that can use tools",
    parakeet: "a one-time download of Parakeet",
    phonon: "a one-time download of Phonon",
    both: "a one-time download of Parakeet and Phonon",
    voiceKey: "a key for the cloud voice",
  },
  pay: {
    provider: "the use of the model",
    claw: "the model your agent uses",
    stt: "the transcription",
    tts: "the voice",
    free: " The app is free.",
    nothing: "Nothing.",
  },
  listening: "Listening",
  thinking: "Thinking…",
  yesOrNo: "Say yes or no",
  yes: "Yes",
  pause: "Pause the animation",
  resume: "Resume the animation",
  ear: (mine, wrong) =>
    mine + wrong
      ? `${mine} ${mine === 1 ? "recording" : "recordings"} of yours, ${wrong} false ${wrong === 1 ? "wake" : "wakes"}. Tap the map to add more.`
      : "Tap the map to record your phrase for the first time.",
  demo: [
    [
      { is: "listen", text: "Tell Ana I’m running twenty minutes late", time: 3 },
      { is: "think", time: 1.6, steps: [["i-search", "Find Ana in your contacts"]] },
      {
        is: "ask",
        text: "I’ll tell Ana: “I’m running about twenty minutes late”. Shall I send it?",
        yes: [
          { is: "think", time: 1.1, steps: [["i-msg", "Send message"]] },
          { is: "speak", text: "Sent.", time: 1.9 },
        ],
        no: [{ is: "speak", text: "OK, I won’t send it.", time: 2 }],
      },
    ],
    [
      { is: "listen", text: "Find an open pharmacy on my way home", time: 3 },
      {
        is: "think",
        time: 2.4,
        steps: [
          ["i-pin", "Search along your route"],
          ["i-time", "Check what is open"],
        ],
      },
      {
        is: "ask",
        text: "Bridge Pharmacy is on your way, four minutes from here, and it closes at ten. Shall we go?",
        yes: [
          { is: "think", time: 1, steps: [["i-pin", "Open the route"]] },
          { is: "speak", text: "Route started.", time: 1.9 },
        ],
        no: [{ is: "speak", text: "All right.", time: 1.6 }],
      },
    ],
    [
      { is: "listen", text: "Set ten minutes for the pasta", time: 2.5 },
      { is: "think", time: 1.1, steps: [["i-time", "10-minute timer"]] },
      { is: "speak", text: "Done.", time: 1.6 },
    ],
    [
      { is: "listen", text: "Is the home server still up?", time: 2.6 },
      {
        is: "think",
        time: 3,
        steps: [
          ["i-term", "Your agent: check the service"],
          ["i-term", "Your agent: look at the disk"],
        ],
      },
      { is: "speak", text: "Yes. It has been up for twelve days, and the disk is half full.", time: 4.6 },
    ],
  ],
  hero: [
    [
      { is: "listen", text: "Find an open pharmacy on my way home", time: 3.3 },
      {
        is: "think",
        time: 2.1,
        steps: [
          ["i-pin", "Search along your route"],
          ["i-time", "Check opening hours"],
        ],
      },
      { is: "ask", text: "Bridge Pharmacy is on your way, four minutes from here. It closes at ten. Shall we go?", time: 6, answer: 1.1 },
      { is: "think", time: 1.1, steps: [["i-pin", "Open the route"]] },
      { is: "speak", text: "Route started.", time: 2.2 },
    ],
    [
      { is: "listen", text: "What do I have tomorrow?", time: 2.3 },
      { is: "think", time: 1.2, steps: [["i-cal", "Check your calendar"]] },
      { is: "speak", text: "Two things. The dentist at half past ten, and dinner with Ana at nine.", time: 6 },
    ],
    [
      { is: "listen", text: "Check if the home server is still up", time: 3 },
      {
        is: "think",
        time: 2.4,
        steps: [
          ["i-term", "Check the service"],
          ["i-term", "Look at the disk"],
        ],
      },
      { is: "speak", text: "Yes. It has been up for twelve days, and the disk is half full.", time: 5.6 },
    ],
  ],
};
