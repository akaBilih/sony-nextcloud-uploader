# Nextcloud Sync para la RX100 V: guía de uso

Versión 0.6.0. Esta app sube a tu Nextcloud las fotos y vídeos de la tarjeta según unas **reglas** que tú defines
(fechas, tipos de archivo y carpeta de destino). Se configura desde el móvil y nunca borra ni cambia nada de la
tarjeta: solo la lee.

## 1. Lo que necesitas

- La cámara con la app instalada (con PMCA-RE RELOADED).
- Un Nextcloud accesible por **https://** desde la red donde vayas a subir.
- Una **contraseña de aplicación** de Nextcloud (no tu contraseña normal): Nextcloud → Ajustes personales →
  Seguridad → «Crear nueva contraseña de aplicación». Puedes revocarla allí cuando quieras.
- Un Wi-Fi que la cámara conozca. Si aún no lo conoce, se configura en los ajustes Wi-Fi de la propia cámara (desde
  la app: MENU → Opciones → «Ajustes Wi-Fi de la cámara»).

## 2. Botones de la cámara

En la parte de abajo de cada pantalla se ve qué hace cada botón.

| Pantalla | ENTER | MENU | ▶ (derecha) | ▲ ▼ | 🗑 (papelera) |
|---|---|---|---|---|---|
| Inicio | Subir | Opciones | Configurar desde el móvil | ▼ Revisar fotos | Salir |
| Subiendo | Pausar / Reanudar | — | — | Ver lista | Parar y salir |
| Móvil | Nuevo PIN | Ajustes Wi-Fi | — | — | Cerrar y apagar el Wi-Fi |
| Opciones | Elegir | — | — | Mover | Volver |

Para salir de la app: 🗑 en Inicio, o MENU → Opciones → «Salir de la app».
Para enviar una pantalla exacta: MENU → Opciones → «Captura de pantalla (en 5 s)». Vuelve a Inicio; ve a la
pantalla que quieras y a los 5 s se guarda en `NCSYNC/SHOT001.PNG` (002, 003…).
| ¿Quién sube? / Cambiar cuenta | Elegir | — | ◀ ▶ ▲ ▼ mueven | ▲ ▼ cambian de fila | Salir de la app / Volver |
| Revisar | No subir / Sí subir | Todo el día: no / sí | ◀ ▶ mueven | ▲ ▼ cambian de fila (y de día) | Volver |

## 3. Primera configuración desde el móvil

1. Abre la app y pulsa **▶** («Móvil»). La cámara enciende el Wi-Fi y muestra una dirección (también como
   código QR) y un **PIN de 6 cifras**.
2. Con el móvil en **la misma red Wi-Fi**, escanea el QR o escribe la dirección (por ejemplo
   `http://192.0.2.42:8080`) en el navegador.
3. Escribe el PIN. Tras 5 PIN incorrectos la página se bloquea un minuto.
4. Pestaña **Cuentas**:
   - Pulsa **+** y añade tu servidor: un nombre (p. ej. «Casa») y la dirección `https://…` de tu Nextcloud.
   - En el servidor, «+ Añadir cuenta en este servidor»: nombre visible, usuario de Nextcloud y contraseña de
     aplicación.
   - Pulsa **Probar conexión**. Si todo va bien aparece «TLS 1.3 OK» (o 1.2) y el tiempo que tardó.
   - Pulsa **Guardar**.
5. Pestaña **Reglas**: pulsa **+** y crea una regla (ver el apartado 4).
6. Pestaña **Estado**: verás cuántas fotos quedan pendientes. Puedes pulsar **Subir** desde ahí o desde la cámara.
7. Cuando termines, en la cámara pulsa 🗑 («Cerrar y apagar Wi-Fi»). Si no lo haces, la página se cierra sola
   tras **2 minutos** sin usarla, para ahorrar batería.

> ⚠ La página del móvil va **sin cifrar** por tu Wi-Fi (la cámara no puede tener un certificado para su propia
> dirección). Configura las contraseñas solo en una red de confianza, como la de casa o el punto de acceso de tu
> móvil. La subida a Nextcloud, en cambio, siempre va cifrada con TLS y con el certificado comprobado.

## 4. Reglas

Cada regla dice: «las fotos tomadas **desde** tal día **hasta** tal día, de estos **tipos**, van a esta **cuenta** y
a esta **carpeta**».

- **Hasta vacío** = la regla sigue abierta: también entrarán las fotos que hagas más adelante.
- **Tipos**: JPG, ARW (RAW) y Vídeo.
- **Carpeta destino** admite estas piezas, que se sustituyen por la fecha de la foto:
  `{yyyy}` año, `{yy}` año con 2 cifras, `{MM}` mes, `{dd}` día, `{yyyy-MM-dd}` fecha completa y `{kind}` tipo.
  Debajo del campo se ve un ejemplo en vivo, p. ej. `DSC00047.ARW → /Fotos/2026/2026-12-05/`.
- **Orden**: cada foto va a la **primera** regla que encaje, de arriba abajo. Usa ↑ ↓ para reordenarlas.
- Una regla se puede desactivar sin borrarla (casilla «Activa»).
- La fecha de cada foto es la que guardó la cámara (EXIF) en su hora local. En los vídeos se usa la fecha del
  archivo.
- Las carpetas que falten se crean solas en Nextcloud.

## 4b. Cuentas: quién usa la cámara (0.7.3)

Cada **cuenta** (un usuario de Nextcloud en un servidor, por ejemplo «alex» y «sam») es una persona que
usa la cámara y tiene **sus propias reglas**: una regla siempre sube a la cuenta a la que pertenece. Solo se usan las
reglas de la cuenta activa. Los servidores son comunes. (Hasta 0.7.2 había «perfiles» aparte; ya no.)

- **En el móvil**, pestaña Cuentas: «Añadir cuenta en este servidor» pide el usuario de Nextcloud, su contraseña de
  aplicación (no la normal: Nextcloud → Ajustes personales → Seguridad) y, si quieres, una etiqueta (lo que verás en la
  cámara; vacía = el usuario). Borrar una cuenta borra también sus reglas, tras confirmarlo (en Nextcloud no se toca nada).
- Arriba de Estado y Reglas están las pastillas de las cuentas y «+ Nueva cuenta». Pulsar una cambia la cuenta que usa
  la cámara; Reglas muestra y edita las reglas de esa cuenta. No se puede cambiar durante una subida.
- **En la cámara**, si hay más de una cuenta, al abrir la app sale «¿Quién sube?» a pantalla completa: una casilla por
  cuenta y una última, «Gestionar cuentas», que abre la pantalla del móvil. El foco empieza en la última usada, así que
  ENTER basta. ◀ ▶ ▲ ▼ (o la rueda) mueven el foco y 🗑 sale de la app.
- También: MENU → Opciones → «Cambiar cuenta» (la misma pantalla; 🗑 vuelve a Opciones).
- La cabecera muestra la cuenta activa (cuadrado de color con la inicial, y el nombre).
- El registro de lo ya subido es común: la misma foto a la misma cuenta y carpeta no se sube dos veces.
- MENU → Opciones → «Tamaño de pantalla: ◀ 125 % ▶»: ◀ ▶ (o ENTER) cambian el tamaño de todo (100, 110, 115, 125 o
  135 %) al momento; se recuerda.

## 4c. Revisar: que algunas fotos no se suban

A veces hay fotos que no quieres en la nube (una prueba, una repetida, una que no toca). Sin borrarlas de la tarjeta:

- **En la cámara:** en Inicio pulsa **▼**. Sale una cuadrícula con las fotos pendientes del día más reciente,
  con la vista previa que la cámara guarda dentro de cada foto. Muévete con ◀ ▶ ▲ ▼ (al pasar del final de un día
  se salta al siguiente). **ENTER** marca la foto como «No subir» (se apaga y lleva una banda roja); ENTER otra vez
  la vuelve a permitir. **MENU** marca o desmarca todo el día. 🗑 vuelve a Inicio.
- **En el móvil:** Estado → «Revisar fotos». Elige el día y toca una foto para marcarla o desmarcarla.
- Un **RAW y su JPG** (mismo nombre) son una sola casilla y se marcan juntos. Los vídeos salen como «Vídeo», sin
  vista previa.
- Lo marcado vale para **todos los perfiles**, se guarda en la memoria interna de la cámara y se recuerda aunque la
  apagues. **En la tarjeta no se cambia nada**: ni se borra ni se protege ninguna foto.
- Inicio y el móvil dicen cuántas hay marcadas. Mientras sube, no se puede cambiar (se rechaza con un aviso).

## 5. Subir

1. Abre la app. En Inicio verás «LISTO PARA SUBIR», cuántas fotos y megas quedan, el tiempo estimado y lo
   pendiente por regla.
2. Pulsa **ENTER**. La cámara enciende el Wi-Fi, se conecta y sube una foto tras otra.
3. Durante la subida:
   - **ENTER** pausa al acabar la foto actual; otra vez ENTER reanuda.
   - **▲ ▼** muestra la lista.
   - **🗑** para la subida al momento y vuelve a Inicio con el resumen; la app sigue abierta. Lo ya subido queda
     apuntado. Para salir: 🗑 en Inicio o MENU → Opciones → Salir.
   - Van **dos archivos a la vez** (MENU → Opciones → «Subidas en paralelo»): mientras Nextcloud termina uno, ya se
     envía el siguiente. El segundo sale en la línea de la carpeta: «+ NOMBRE 45 %».
   - Para ahorrar batería, la pantalla se oscurece tras 20 s sin tocar nada. Cualquier botón la vuelve a encender;
     ese primer botón solo despierta la pantalla, no hace nada más. La cámara no avisa de cuándo está enchufada: si lo
     está, pon MENU → Opciones → «Enchufada: Sí» y no se oscurece ni hay límite de batería (vuelve a «No» al abrir).
   - MENU → Opciones → «Apagar pantalla al subir: Sí» la apaga del todo en vez de oscurecerla. Viene en **No** desde
     la 0.7.5: en la RX100 V el Wi-Fi se cortaba poco después de apagarla.
   - Si el Wi-Fi se corta durante la subida, la app espera hasta 60 s a que vuelva (pidiéndole que se reconecte) y
     envía de nuevo el mismo archivo; no lo cuenta como fallo. Si no vuelve, para con «Se perdió el Wi-Fi».
4. Al acabar verás el resumen: subidas, las que ya estaban en el servidor y fallos.

> 💡 **Velocidad:** la antena de la cámara es pequeña y emite con poca potencia; aunque marque buena señal, al router
> le cuesta oírla. Con el **punto de acceso del móvil al lado de la cámara** sube unas tres veces más rápido
> (medido en la RX100 V: ~1,3 MB/s con el móvil al lado, ~0,4 MB/s directa al router de casa). El móvil hace de
> repetidor, aunque él mismo esté conectado al Wi-Fi de casa.

Lo que ya se subió queda en un registro (`NCSYNC/LEDGER.JSN` en la tarjeta) y no se vuelve a subir. Si un archivo
ya existe en Nextcloud con el mismo tamaño se da por subido; si existe con otro tamaño **no se sobrescribe**: se
cuenta como conflicto y se anota en el registro.

### Batería

- La batería se ve arriba a la derecha.
- Por debajo del 20 % sale un aviso.
- Por debajo del 10 % la cámara pregunta antes de empezar (ENTER = subir igualmente).
- Por debajo del 5 % no empieza: carga la cámara.
- El registro anota cuánta batería gastó cada subida (% por cada 100 MB, y el voltaje).
- Mientras la app está parada (sin subir y sin la página del móvil abierta), la cámara se puede apagar sola con
  su temporizador de ahorro de energía, como en el modo normal. Durante una subida o con la página del móvil
  abierta no se apaga.

## 6. Si algo falla

| Mensaje | Qué hacer |
|---|---|
| Falta configurar | Pulsa ▶ y completa servidor, cuenta y regla desde el móvil. |
| Nextcloud rechaza el usuario o la contraseña | Crea una contraseña de aplicación nueva y escríbela en Cuentas → Editar. |
| La contraseña guardada no se puede leer | Vuelve a escribirla en Cuentas (pasa si se borraron los datos de la app). |
| Certificado rechazado | El certificado del servidor no es válido para esa dirección o ha caducado. La app no se salta esta comprobación. |
| El reloj de la cámara está mal | Pon la fecha y hora correctas en los ajustes de la cámara: sin ellas no se pueden comprobar los certificados. |
| Sin Wi-Fi | MENU → Ajustes Wi-Fi de la cámara, y comprueba que la red esté al alcance. |
| La página del móvil no carga | Comprueba que el móvil esté en la misma red y que la cámara siga en la pantalla «Móvil». |

Los informes están en la carpeta **NCSYNC** de la tarjeta: `LOG.TXT` (registro), `STAGE2.TXT` (última subida) y
`SPEED.TXT` (prueba de velocidad). El registro también se descarga desde la página del móvil (Estado →
«Descargar registro completo»). El registro **nunca** contiene contraseñas.

Si la cámara entera se reinicia o se apaga con la app abierta, al volver a abrirla el registro dice «Previous run
ended abruptly» con la última línea «HB:» (se escribe cada 10 s: pantalla, memoria, batería). Manda `LOG.TXT`.

> Para instalar por USB usa siempre `--cert` con el certificado de pruebas de RELOADED:
> `pmca-console install --apk app-release.apk --cert reloaded-test-cert-geotrust-expired-root.pem`. Sin él, la
> instalación falla con «error 201 (SSL error)» cuando la cámara tiene la hora puesta (por ejemplo, tras usar el
> Wi-Fi). No hace falta quitar la batería. La causa y la solución están explicadas en
> [masterflai/pmca-re-reloaded#30](https://github.com/masterflai/pmca-re-reloaded/issues/30).

## 7. Seguridad: lo que protege y lo que no

- Las contraseñas de aplicación se guardan **cifradas** (AES-256-GCM) en la memoria interna de la app, no en la
  tarjeta. La clave está en otro archivo de esa misma memoria interna.
- Esto protege **las copias** de la configuración (por ejemplo, si alguien copia el archivo de ajustes). **No**
  protege frente a alguien que tenga la cámara y acceso de administrador (root) a su sistema: con la clave al lado,
  podría descifrarla. Por eso conviene usar una contraseña de aplicación, que puedes revocar en Nextcloud en
  cualquier momento sin cambiar tu contraseña principal.
- La página del móvil nunca devuelve la contraseña: solo indica «contraseña guardada (cifrada)». Para cambiarla,
  escribe una nueva.
- Si cambias la dirección del servidor o el usuario de una cuenta, la contraseña guardada se descarta y hay que
  escribirla otra vez. Así nadie puede desviar tu contraseña a otro servidor.
- La página del móvil pide PIN, se bloquea tras 5 intentos fallidos, cada PIN nuevo cierra las sesiones abiertas
  y se apaga sola tras 2 minutos sin uso.

## 8. Lista de pruebas en la cámara (0.7.0)

1. Instalar 0.7.0 con RELOADED y abrir: la cabecera muestra el nombre, el Wi-Fi y la batería; Inicio aparece con
   el diseño oscuro y los textos en español.
2. ▶: aparecen la dirección, el QR y el PIN. El QR se puede escanear con el móvil.
3. En el móvil: un PIN incorrecto da «PIN incorrecto. Te quedan 4 intentos»; con el correcto entras.
4. Cuentas: «Probar conexión» con tu Nextcloud → «TLS 1.3 OK». Guardar. Recargar la página: la contraseña **no**
   aparece, solo «contraseña guardada (cifrada)».
5. Reglas: crear una regla con «Hasta» vacío; el ejemplo de carpeta cambia al escribir; ↑ ↓ reordenan.
6. Estado: el número de pendientes coincide con la pantalla de la cámara.
7. Dejar la página sin tocar 2 minutos: la cámara cierra la pantalla «Móvil» y lo indica.
8. Subir desde la cámara (ENTER): a los 20 s la pantalla se apaga del todo (o se oscurece); un botón la enciende
   y se ve el progreso al día. LOG.TXT dice cuál de las dos pasó («Display: output …» o «Screen dimmed»).
9. ENTER durante la subida: pausa al acabar la foto; ENTER otra vez: reanuda.
10. Pausar o parar desde el móvil también funciona.
11. 🗑 durante la subida: para y sale. Al volver a abrir, lo subido no aparece como pendiente.
12. `NCSYNC/LOG.TXT`: aparecen la línea de batería («Energy: battery … %/100 MB») y ninguna contraseña.
13. Con la batería por debajo del 20 %: aviso; por debajo del 10 %: pregunta antes de subir.
14. Opcional: prueba de velocidad (MENU → Opciones) y enviar `SPEED.TXT`.
15. Ahorro: dejar la app en Inicio sin tocar nada. La cámara debe apagarse sola al pasar su «Inicio ahorro
    energía» (ajuste de la cámara). Durante una subida no debe apagarse.
16. Perfiles: tras instalar sobre 0.5.x, la cabecera muestra tu perfil (inicial + nombre) y las reglas siguen igual.
17. En el móvil, Reglas → «+ Añadir perfil» «Familia» con una regla propia. Aparecen las pastillas arriba.
18. Pulsar la pastilla «Familia»: la cámara cambia de perfil (cabecera e Inicio) y los pendientes son los de sus
    reglas. Durante una subida el cambio se rechaza con un aviso.
19. Cerrar y abrir la app: sale «¿Quién eres?» a pantalla completa, con una casilla por perfil y el foco en «Familia».
    ◀ ▶ mueven el foco; ENTER entra con un fundido a Inicio. «Gestionar perfiles» abre la pantalla del móvil.
20. MENU → Opciones → «Cambiar perfil» → elegir «Biel»: vuelve a sus reglas.
21. Revisar: en Inicio, ▼. Sale la cuadrícula del día más reciente con las vistas previas (la primera vez tardan un
    momento en aparecer). Un RAW+JPG sale una vez, con la etiqueta «RAW+JPG».
22. ENTER sobre una foto: banda roja «No subir»; la línea de abajo dice «NO se subirá». 🗑: Inicio cuenta una foto
    menos (dos archivos menos si era RAW+JPG) y dice «Marcadas «no subir»: 1». Si marcas todo lo pendiente, Inicio
    dice «NADA PENDIENTE» (no «TODO SUBIDO»).
23. En el móvil, Estado → «Revisar fotos»: la misma foto aparece marcada. Tocarla la vuelve a permitir; la cámara lo
    refleja en Inicio.
24. MENU en Revisar: marca todo el día; MENU otra vez: lo desmarca.
25. Subir: lo marcado no se sube. Cerrar y abrir la app: sigue marcado. La foto sigue en la tarjeta y se ve normal en
    el visor de la cámara.
26. Pantalla: no hay barra gris «Nextcloud Sync» arriba; en Inicio caben la cabecera, la tarjeta, las reglas y los
    cinco botones de abajo (con «Salir»). En LOG.TXT hay una línea «Display: … UI scale …».
27. Opciones: bajar hasta «Salir de la app»; la fila marcada siempre se ve entera, nunca bajo los botones.
28. Móvil (▶): el QR, la dirección en una línea y el PIN se ven enteros.
29. Con el móvil conectado, añadir un perfil en la web; 🗑 en la cámara: sale «Cambiar perfil» con el nuevo.
30. Opciones → «Captura de pantalla»: a los 5 s aparece «Pantalla guardada en NCSYNC/SHOT001.PNG».
31. (0.7.1) Arriba a la izquierda, el logo de Nextcloud con los tres aros separados y sin el texto; todo un poco más
    grande que en 0.7.0 y los cinco botones de abajo caben en una línea.
32. LOG.TXT al arrancar, bajo «== Settings»: «config.json (…, N bytes): 2 profiles: Biel [p1] (1 rule, active),
    Familia [p2] (0 rules); …». Si solo pone «1 profile», la cámara no tiene guardado el segundo perfil.
33. Rueda trasera: en Opciones sube y baja la fila marcada; en «¿Quién sube?» y en Revisar pasa de una a otra. La
    primera vez que se gira, LOG.TXT apunta «Dial scan code …».
34. Una tecla que la app no usa queda en LOG.TXT como «Key not used: scan code …» (una vez por tecla).
35. (0.7.3) Tras instalar: LOG.TXT bajo «== Settings» dice «Profiles are accounts now: active profile p1 -> account a1,
    rule … p1 -> a1» (una sola vez) y «… 2 profiles: alex [a1] (1 rule, active), sam [a2] (0 rules)».
36. Al abrir la app sale «¿Quién sube?» con las dos cuentas. Elegir la segunda: Inicio dice que no tiene reglas.
37. En el móvil, Reglas: pastillas de las cuentas; con la segunda marcada, «+» crea una regla suya (sin elegir cuenta).
    En la cámara, Inicio muestra lo pendiente de esa cuenta. LOG.TXT: «Phone: rule added: … -> a2».
38. Cuentas → Editar: primero el usuario de Nextcloud, la contraseña de aplicación y la etiqueta (opcional).
39. Opciones → «Tamaño de pantalla»: ◀ ▶ entre 100 % y 135 %; todo se rehace al momento. A 135 % comprobar Inicio,
    Opciones, Móvil, «¿Quién sube?», Revisar y Subida: nada cortado ni fuera de la pantalla (si algo se sale, dímelo con
    una captura: Opciones → «Captura de pantalla»). Cerrar y abrir: se mantiene. LOG.TXT: «screen size N %».
40. Un guardado del móvil que la cámara rechaza queda en LOG.TXT como «Phone: PUT /api/config -> 400 …».
41. (0.7.4) Con la cámara enchufada: la cabecera muestra «⚡» y la página «⚡ Enchufada»; la pantalla no se oscurece ni
    se apaga y la cámara no se apaga sola; LOG.TXT dice «Power: external». Al desenchufar: «Power: battery» y vuelven
    los ahorros.
42. (0.7.4) Con dos cuentas, «¿Quién sube?» sale una vez al abrir; enchufar/desenchufar o un aviso de la cámara no lo
    vuelven a mostrar. En LOG.TXT cada pausa sale como «Paused (…)» y cada cierre como «Destroyed (…)».
43. (0.7.4) Salir con TRASH después de usar el Wi-Fi: la app se cierra al momento, sin aviso de la batería. Instalar
    otra vez con `--cert reloaded-test-cert-geotrust-expired-root.pem`: sin error 201.
44. (0.7.5) MENU → Opciones → «Apagar pantalla al subir: ◀ No ▶» (por defecto): ◀ ▶ o ENTER lo cambian a Sí y se
    guarda (sigue igual al reabrir). Con Sí, una subida larga apaga la pantalla («Screen output switched off» en
    LOG.TXT); con No solo la oscurece.
45. (0.7.5) Con la app abierta, LOG.TXT tiene una línea «HB: …» cada 10 s. Quitar la batería con la app abierta y
    volver a abrirla: «Previous run ended abruptly; last heartbeat: …». Salir normal (🗑) y reabrir: sin ese aviso.
46. (0.7.5) Durante una subida, apagar el router (o alejarse) unos 20 s y volver: la subida sigue con el mismo archivo,
    sin fallos («Network lost … / Network back after … s» en LOG.TXT). Sin router más de 60 s: para con «Se perdió el
    Wi-Fi».
47. (0.7.5) Enchufar el cable USB con la app abierta: LOG.TXT tiene «Power event: …» y, en las líneas «HB:», todas las
    fuentes de corriente («battery broadcast …; USB state …; kernel …»). Mandar LOG.TXT aunque no salga «⚡».
48. (0.7.6) Durante una subida, la pantalla muestra la señal: «Wi-Fi ●●○○ -83 dBm · 5 Mbps»; por debajo de -80 dBm,
    en naranja, «Señal débil: acerca la cámara al router».
49. (0.7.6) Cortar el Wi-Fi a mitad de un ARW y dejar que vuelva: el archivo se vuelve a enviar y llega bien (sin
    «423 Locked»). En Nextcloud no queda ningún archivo oculto «.DSC….upload-…».
50. (0.7.6) Opciones → «Prueba de velocidad»: la fila del registro va diciendo la fase («1/3 reading the card…»,
    «2/3 encryption…», «3/3 network…», «sending with …»), con la última línea siempre visible; al acabar, «✓ Prueba
    terminada: ver NCSYNC/SPEED.TXT» (última línea de SPEED.TXT: «Speed test done …»). Salir a mitad: SPEED.TXT tiene
    lo medido hasta entonces.
51. (0.7.7) MENU → Opciones → «Cifrado de subida: ◀ Automático ▶»: ◀ ▶ o ENTER pasan por «Rápido (de la cámara)» y
    «Compatible (BouncyCastle)»; se guarda. Con una subida en marcha no cambia. Comparar los MB/s de cada archivo en
    LOG.TXT con Automático y con Rápido. Las dos comprueban el certificado igual.
52. (0.7.7) LOG.TXT al abrir: «TCP send buffer: … KB» y las líneas «Sony power API / Sony status factors / Sony
    properties». Enchufar el cable con la app abierta: ¿sale «Sony status factors changed: …» o «Sony power: …»?
53. (0.7.9) Parar a mitad de un ARW, una vez con «Rápido» y otra con «Automático»: 🗑 «Parar» → «Parando…» en
    menos de 1 s, luego Inicio con «Parado: N subidas, M pendientes». La app sigue abierta y el Wi-Fi se apaga (salvo
    con la página del móvil abierta). En LOG.TXT: «Upload stopped by user, staying in the app» y «Stopped … ms after
    Stop». Lo mismo en pausa: «Parando…» y a Inicio.
54. (0.7.9) Salir durante una subida: 🗑 «Parar», y después 🗑 en Inicio o MENU → Opciones → Salir.
55. (0.7.9) MENU → Opciones → «Orden de subida: ◀ Por fecha ▶» → «JPG primero, luego RAW»: la subida manda todos los
    JPG, luego los ARW y por último los vídeos, cada grupo por fecha. LOG.TXT: «== Upload … order jpgFirst».
56. (0.7.9) LOG.TXT, debajo de cada archivo subido: «times: before …, reply …, size check skipped, rename …, ledger …;
    sending: card read …, network …». Dice dónde se va el tiempo después de mandar los bytes.
57. (0.7.9) Página del móvil → Estado → «Probar velocidad del Wi-Fi» (sin subida en marcha): muestra los MB/s sin
    cifrado ni tarjeta; LOG.TXT: «Phone: Wi-Fi speed test (no TLS, no card): …».
58. (0.8.0) Opciones → «Cifrado de subida: ◀ Automático (rápido con respaldo) ▶» es lo normal: en LOG.TXT, «TLS
    connection to …: platform TLSv1.2 …» y los MB/s de «Rápido». Si estaba en «Compatible (BouncyCastle)» se queda así.
59. (0.8.0) Parar a mitad de un archivo y volver a subir: en LOG.TXT, «Removed 1 unfinished upload(s) left in … by an
    earlier run: [.DSC….upload-…]» y en Nextcloud (con archivos ocultos visibles) no queda ningún «.upload-».
60. (0.8.1) Opciones → «Subidas en paralelo: ◀ 2 ▶» (lo normal): en la pantalla de subida, en la línea de la carpeta, sale
    «+ OTRO.JPG 45 % · /carpeta/» (el segundo que va a la vez). LOG.TXT: «== Upload … 2 at a time» y dos «TLS connection».
    Comparar con «1» subiendo los mismos archivos: el «… s in all = … overall» de la línea «Sent», no los MB/s de cada
    archivo (con dos a la vez cada uno va más lento, pero el total acaba antes).
61. (0.8.1) Parar con dos archivos a la vez: «Parando…» en menos de 1 s, Inicio con el resumen; ningún archivo a
    medias queda con su nombre final en Nextcloud.
62. (0.8.1) Opciones → «Enchufada (sin ahorro de batería): ◀ Sí ▶» con el cable puesto: no se oscurece la pantalla y no
    hay límite de batería; al salir y volver a abrir la app vuelve a «No». LOG.TXT: «Option: plugged in = yes …».
63. (0.8.2) Abrir la app: en LOG.TXT, al principio, «== Storage: internal (/data) … free of …; card … free of …»,
    la línea «app folder …» y, si hay, «big: …». Mandarme ese trozo: dice qué llena la memoria interna.
64. (0.8.3) Cambiar el nombre de una cuenta desde el móvil: se guarda sin error, y LOG.TXT dice antes «Saving
    settings; internal … free of …». Si aun así no cabe, el móvil dice «Memoria interna llena: no se ha guardado»
    y los ajustes anteriores siguen igual. En la tarjeta nunca aparece NCSYNC/CONFIG.JSN (desde la 0.8.4, si queda
    uno de la 0.8.2 se borra sin leerlo: «old card copy CONFIG.JSN deleted»).
65. (0.8.2) Página del móvil abierta en Configuración, tocando o escribiendo de vez en cuando durante más de 3 min:
    no se cierra. LOG.TXT: «Wi-Fi lock (high performance) and wake lock held (phone)». Sin tocar nada (ni el móvil
    ni la cámara) se cierra a los ~2 min: «Phone page idle for 2 min». Si se corta antes, mandarme LOG.TXT: las
    líneas «Wi-Fi … (phone page open)» dicen qué hizo el Wi-Fi, y «Phone page closed (…)» dice por qué se cerró
    (por ejemplo «key trash» si se pulsó la papelera en la cámara).
66. (0.8.2) Los «HB:» llevan el detalle de alimentación solo cuando cambia; si no, «(sources unchanged)». Cuando
    LOG.TXT pasa de 1 MB pasa a llamarse LOG1.TXT y empieza uno nuevo (también se descarga desde la página).
67. (0.8.3) Al abrir: «== Storage: internal (/data) … free of 891 KB» con unos 180 KB libres (antes 1 KB), «app
    package … 658 KB» y «old preview cache in internal memory deleted». Si quedan menos de 50 KB libres, la cámara
    avisa «Memoria interna de la cámara casi llena».
68. (0.8.3) Revisar fotos (la cuadrícula): las miniaturas salen bien, y en la tarjeta aparece NCSYNC/CACHE con
    archivos «XXXXXXXX.BIN». Al volver a la cuadrícula, las miniaturas salen igual (desde la caché).
69. (0.8.3) Subida normal (cifrado «Automático»): igual que antes. Opciones → cifrado «Compatible (BouncyCastle)»:
    también sube; LOG.TXT dice «TLS 1.3 TLS_CHACHA20_POLY1305_SHA256» (o AES_128_GCM).
70. (0.8.4) Móvil → Cuentas: cada cuenta tiene «Activada». Pulsarlo en una: pasa a «Desactivada», la fila se ve
    apagada y sale «Cuenta desactivada: no sale en la cámara y sus reglas no se usan (no se borra nada)». En la
    cámara ya no sale en el selector ni en las píldoras; sus fotos no se cuentan como pendientes. LOG.TXT: «Phone:
    account disabled: <nombre> [aN]».
71. (0.8.4) Volver a pulsarla («Desactivada» → «Activada»): vuelve a salir con sus reglas y su contraseña, sin
    escribir nada. Si estaba elegida en la cámara al apagarla, la cámara pasa a la primera cuenta activada.
72. (0.8.4) Apagar todas: Inicio dice «No hay ninguna cuenta activada: actívala desde el móvil» y no deja subir.
73. (0.8.4) Cambiar el nombre de una cuenta desde el móvil, salir de la app y volver a abrirla (y después instalar
    otra versión encima): el nombre sigue. Al abrir, LOG.TXT dice en «== Settings» «encryption key kept» y el
    nombre nuevo en la línea «config.json (… bytes): … <nombre> [a1] …». Si dice «encryption key NEW», la
    memoria interna de la app se había borrado (por ejemplo, desinstalar antes de instalar).
74. (0.8.5) Página del móvil: abajo de cada pestaña sale «Nextcloud Sync 0.8.5» (la versión de la app de la
    cámara). En Cuentas, en un móvil estrecho, el botón «Activada / Desactivada» sale debajo del nombre de cada cuenta.
