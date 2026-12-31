/*
 * Novedades de cada versión. Se muestran una vez en una ventana al abrir la app tras actualizar.
 *
 * AL PUBLICAR UNA VERSIÓN: añade una entrada nueva ARRIBA del todo, con el mismo número que
 * versionName en android/AndroidManifest.xml. Frases cortas, pensadas para el usuario (no técnicas).
 *   tipo "new" = Nuevo · "fix" = Corregido · "imp" = Mejorado
 *
 * Solo lo que el usuario nota respecto a la versión anterior publicada (no los arreglos internos
 * hechos durante el desarrollo). Unas 6–8 líneas; juntar lo parecido en una sola.
 */
window.CHANGELOG = [
  {
    version: "0.26",
    items: [
      ["imp", "La app se entera mucho mejor de cuándo se va y cuándo llega la corriente, también de día con sol, y marca la hora exacta en la gráfica."],
      ["new", "Gráfica: con ‹ 📅 › puedes ver cualquier día pasado, completo de 00:00 a 24:00."],
      ["new", "Gráfica a pantalla completa: toca el botón de las cuatro flechas, junto al «?». Atrás la cierra."],
      ["fix", "Autonomía: tras irse la corriente con la batería llena, ya no sale un número enorme (como 70 h)."],
      ["fix", "«Esta noche» ya no dice «no llegas» cuando ha vuelto la corriente."],
      ["imp", "Las asas de la barra de zoom de la gráfica se agarran mejor con el dedo."]
    ]
  },
  {
    version: "0.25",
    items: [
      ["fix", "Gráfica: se marca «Se fue» también cuando la batería estaba llena, y su texto ya no se corta en el borde."],
      ["fix", "Estado del BMS: ya no dice que balancea una celda que tu batería no tiene."]
    ]
  },
  {
    version: "0.24",
    items: [
      ["fix", "Ya no avisa de que «llegó la corriente» cuando solo sale el sol fuerte tras unas nubes."]
    ]
  },
  {
    version: "0.23",
    items: [
      ["new", "Ayuda en cada tarjeta: toca el «?» de su esquina y un globo te explica qué mide y cómo leerla."],
      ["new", "Botón para compartir o guardar una captura de la app: eliges la calidad (la baja ahorra datos), si va en una imagen o en 3 partes (mejor para WhatsApp) y la carpeta donde guardarla."],
      ["fix", "De día, la app se entera mejor de que volvió la corriente aunque la batería esté casi llena; y si no, puedes marcarlo tú con «¿Ya volvió? Márcalo»."],
      ["imp", "Al cargar, la app dice de dónde viene la energía: del sol, de la red o de los dos (con un icono de torre eléctrica para la red)."],
      ["fix", "Las nubes del cielo ya no tapan el aviso rojo de «Sin corriente»."]
    ]
  },
  {
    version: "0.22",
    items: [
      ["new", "Icono nuevo: una M blanca sobre rojo, también en el título de la app."],
      ["imp", "Botones más claros: «Escanear» busca los BMS cercanos y cada uno de la lista tiene su propio botón «Conectar»."],
      ["fix", "Al girar la tablet de horizontal a vertical, la app ya no se queda estrecha y pegada a un lado."]
    ]
  },
  {
    version: "0.21",
    items: [
      ["new", "Actualizaciones con un botón: la app te avisa cuando hay una versión nueva y se actualiza sola, sin perder tus datos (en Acerca de puedes buscarla o desactivar el aviso)."],
      ["new", "Widget para la pantalla de inicio: SOC, consumo y autonomía sin abrir la app. Mantén pulsado un hueco de la pantalla de inicio → Widgets → Must Manager."],
      ["new", "Sin corriente: cuando se va la electricidad de la calle, la app muestra desde qué hora y cuántas horas llevas sin ella (también en el widget)."],
      ["new", "Alarma de batería baja: al 20 % suena como un despertador suave, aunque esté en No molestar. Se activa en la campana."],
      ["new", "Medidor de aparatos (botón del enchufe 🔌): mide cuánto gasta cada aparato de tu casa y mira hasta qué hora llegarías si lo apagas."],
      ["new", "Compatible con baterías de 48 V, como el Must HBP3300 TLV. La app reconoce sola tu batería (celdas, capacidad y kWh) y avisa si hay varias en paralelo."],
      ["new", "Ponle nombre a tu BMS (Casa, Taller…) con el lápiz ✏️ (en la lista o junto a «Conectado a…»), y ajusta en la campana la potencia del inversor y de tus paneles."],
      ["imp", "Gráfica de batería y consumo con zoom (pellizca o usa la barra de abajo), los apagones marcados («Se fue» / «Volvió») y la noche sombreada."],
      ["imp", "Autonomía más realista y estable: usa el consumo medio de los últimos 30 minutos, y el amanecer y el atardecer de cada día según tu provincia (elígela en la campana)."],
      ["imp", "Excel más cómodo (fecha y hora separadas, una columna por celda) y retoques visuales: la carga restante ahora es un depósito de agua que sube y baja (azul y con burbujas mientras carga), números con letra redondeada, gráfica de fondo en los indicadores, ventanas nuevas y más ordenadas, cielo renovado, mejor alto contraste y medidores de «Esta noche» más claros, que ya no se cortan ni se ponen en rojo sin motivo. El botón Atrás cierra las ventanas, y un consejo para que la app no deje de grabar («Mantener abierta», también en Acerca de)."]
    ]
  }
];
