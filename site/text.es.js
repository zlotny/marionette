const TEXT = {
  hi: { morning: "Buenos días", afternoon: "Buenas tardes", night: "Buenas noches" },
  part: {
    stt: {
      name: "Oír",
      android: "El reconocedor de Android, sin conexión",
      parakeet: "Parakeet, sin conexión",
      cloud: "Le llega el audio de tu petición",
    },
    llm: {
      name: "Pensar",
      provider: "OpenAI, Anthropic, Gemini u OpenRouter. Le llega el texto",
      claw: "OpenClaw. Recuerda, aprende y trabaja aparte",
      lan: "Ollama, LM Studio o similar. Le llega el texto",
    },
    tts: {
      name: "Hablar",
      android: "La voz que ya tiene tu móvil",
      phonon: "Phonon, sin conexión",
      cloud: "Le llega el texto de la respuesta",
    },
  },
  and: " y ",
  out: {
    audio: "el audio de lo que pides",
    provider: "lo que pides, en texto, a tu proveedor",
    claw: "lo que pides, en texto, a tu servidor, y de ahí al modelo que uses en él",
    lan: "lo que pides, en texto, a un ordenador de tu red",
    reply: "el texto de la respuesta",
    voiceStays: " Tu voz no sale.",
  },
  need: {
    provider: "Una clave del proveedor",
    claw: "Un servidor con OpenClaw",
    lan: "Un ordenador en tu red con un modelo que sepa usar herramientas",
    parakeet: "descargar Parakeet una vez",
    phonon: "descargar Phonon una vez",
    both: "descargar Parakeet y Phonon una vez",
    voiceKey: "una clave para la voz en la nube",
  },
  pay: {
    provider: "el uso del modelo",
    claw: "el modelo que use tu agente",
    stt: "la transcripción",
    tts: "la voz",
    free: " La app es gratis.",
    nothing: "Nada.",
  },
  listening: "Te escucho",
  thinking: "Pensando…",
  yesOrNo: "Di sí o no",
  yes: "Sí",
  pause: "Pausar la animación",
  resume: "Seguir con la animación",
  ear: (mine, wrong) =>
    mine + wrong
      ? `${mine} ${mine === 1 ? "grabación tuya" : "grabaciones tuyas"}, ${wrong} ${wrong === 1 ? "activación falsa" : "activaciones falsas"}. Toca el mapa para añadir más.`
      : "Toca el mapa para grabar tu frase por primera vez.",
  demo: [
    [
      { is: "listen", text: "Dile a Ana que llego veinte minutos tarde", time: 3 },
      { is: "think", time: 1.6, steps: [["i-search", "Buscar a Ana en tus contactos"]] },
      {
        is: "ask",
        text: "Voy a decirle a Ana: “Llego unos veinte minutos tarde”. ¿Lo envío?",
        yes: [
          { is: "think", time: 1.1, steps: [["i-msg", "Enviar mensaje"]] },
          { is: "speak", text: "Enviado.", time: 1.9 },
        ],
        no: [{ is: "speak", text: "Vale, no lo envío.", time: 2 }],
      },
    ],
    [
      { is: "listen", text: "Busca una farmacia abierta de camino a casa", time: 3 },
      {
        is: "think",
        time: 2.4,
        steps: [
          ["i-pin", "Buscar en tu ruta"],
          ["i-time", "Mirar qué está abierto"],
        ],
      },
      {
        is: "ask",
        text: "La del Puente te pilla de paso, a cuatro minutos, y cierra a las diez. ¿Vamos?",
        yes: [
          { is: "think", time: 1, steps: [["i-pin", "Abrir la ruta"]] },
          { is: "speak", text: "Ruta puesta.", time: 1.9 },
        ],
        no: [{ is: "speak", text: "De acuerdo.", time: 1.6 }],
      },
    ],
    [
      { is: "listen", text: "Pon diez minutos para la pasta", time: 2.5 },
      { is: "think", time: 1.1, steps: [["i-time", "Temporizador de 10 minutos"]] },
      { is: "speak", text: "Hecho.", time: 1.6 },
    ],
    [
      { is: "listen", text: "¿Sigue vivo el servidor de casa?", time: 2.6 },
      {
        is: "think",
        time: 3,
        steps: [
          ["i-term", "Tu agente: comprobar el servicio"],
          ["i-term", "Tu agente: mirar el disco"],
        ],
      },
      { is: "speak", text: "Sí. Lleva doce días encendido y el disco va por la mitad.", time: 4.6 },
    ],
  ],
  hero: [
    [
      { is: "listen", text: "Busca una farmacia abierta de camino a casa", time: 3.3 },
      {
        is: "think",
        time: 2.1,
        steps: [
          ["i-pin", "Buscar en tu ruta"],
          ["i-time", "Mirar el horario"],
        ],
      },
      { is: "ask", text: "La del Puente te pilla de paso, a cuatro minutos. Cierra a las diez. ¿Vamos?", time: 5.4, answer: 1.1 },
      { is: "think", time: 1.1, steps: [["i-pin", "Abrir la ruta"]] },
      { is: "speak", text: "Ruta puesta.", time: 2.2 },
    ],
    [
      { is: "listen", text: "¿Qué tengo mañana?", time: 2.3 },
      { is: "think", time: 1.2, steps: [["i-cal", "Mirar tu calendario"]] },
      { is: "speak", text: "Dos cosas. El dentista a las diez y media, y la cena con Ana a las nueve.", time: 6 },
    ],
    [
      { is: "listen", text: "Mira si el servidor de casa sigue vivo", time: 3 },
      {
        is: "think",
        time: 2.4,
        steps: [
          ["i-term", "Comprobar el servicio"],
          ["i-term", "Mirar el disco"],
        ],
      },
      { is: "speak", text: "Sí. Lleva doce días encendido y el disco va por la mitad.", time: 5.4 },
    ],
  ],
};
