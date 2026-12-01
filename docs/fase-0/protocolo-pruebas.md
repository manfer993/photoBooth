# Fase 0 · Protocolo de pruebas

Las tres pruebas se hacen con el equipo real y deciden si la arquitectura (opción A) se sostiene. Cada una
deja sus resultados en `/sdcard/Android/data/com.manugrafias.photobooth.poc/files/` (CSV + `summary.txt`).
Para sacarlos sin computador: barra inferior de la app → "Exportar resultados" (o "Exportar con fotos") crea un ZIP en
`Descargas/PhotoBooth` y el botón "Compartir" lo envía por WhatsApp, correo o Drive.

La fase 0 sale en dos entregas del mismo APK:

- **Entrega 0.1** (cámara y carga): pruebas 1 y 3.
- **Entrega 0.2** (impresión): prueba 2, con una CP1500 prestada o de exhibición antes de comprarla.

Las pestañas de impresión ya vienen en el APK; se pueden ensayar con "Hardware simulado".

## Preparación común

1. Instalar el APK (`adb install -r poc-release.apk`).
2. Desactivar la optimización de batería para "Photo Booth · Fase 0" (Ajustes → Apps → Batería → Sin restricciones).
3. Cámara en modo **M**, JPEG Large Fine sin RAW, flash conectado, **apagado automático desactivado**, adaptador de
   corriente (batería falsa) conectado.
4. Selector de enfoque del lente en **AF**, modo de AF One Shot.
5. La pantalla del APK queda siempre encendida mientras está abierto.

## Prueba 1 · Vista en vivo, autoenfoque y disparo

**Objetivo:** vista en vivo continua con disparos periódicos sin cortes. Por defecto la prueba dura 2 minutos con
un disparo cada 30 s (4 capturas); se repite hasta que pase. Para el criterio de salida de la fase 0 se hace una
corrida final de 30 minutos con un disparo por minuto.

1. Conectar la T7i al hub USB-C y el hub a la tablet. Si Android pregunta con qué app abrir la cámara, elegir
   "Photo Booth · Fase 0" y marcar "usar siempre" (RNF-14: el permiso se pide una sola vez).
2. Pestaña **Cámara** → Conectar → Iniciar vista en vivo. Verificar que se ve la imagen.
3. Probar a mano: tocar un punto de la imagen (mueve el punto de AF y enfoca), Zoom 5x/10x, Autoenfoque, Disparar.
   Anotar el tiempo de "disparo→imagen" y "descarga".
4. Si el disparo falla, cambiar "Destino de la foto" (SD + tablet / Solo SD / Solo tablet, reconectar) y "AF al
   presionar a fondo" y repetir. Las opciones con SD necesitan tarjeta con espacio; anotar qué "Destino activo" muestra.
5. Pestaña **Prueba 1** → 2 min, cada 30 s, AF antes de disparar → Iniciar prueba. No tocar nada durante la prueba.
   Los errores de captura y las desconexiones aparecen en pantalla y en `summary.txt`.
6. **Retraso de la vista en vivo (RNF-02):** con un cronómetro en el celular frente a la cámara, grabar en
   video la tablet y el cronómetro a la vez; la diferencia entre ambos es el retraso. Repetir 3 veces.
7. Repetir el paso 3 tapando el lente (o apuntando a una pared lisa) para ver cómo se reporta una falla de enfoque.

**Pasa si:** FPS promedio ≥ 15, 0 desconexiones, todas las capturas correctas y retraso < 0,5 s, primero en la
corrida de 2 min y después en la de 30 min.

**Se registra:** `prueba1-*/frames.csv` (fps por ventana de 10 s), `captures.csv` (tiempos de AF, disparo y
descarga), `events.csv` (desconexiones), `captures/` (fotos para revisar foco) y `summary.txt`.

## Prueba 3 · Carga con la cámara en el hub

**Objetivo:** que la tablet no pierda batería en un evento de 3 horas con la cámara conectada.

1. Hub USB-C con Power Delivery: cargador de la tablet al puerto PD, cámara al puerto USB-A/C de datos.
2. Empezar con la batería entre 60 % y 80 % (para ver si sube o baja).
3. Conectar la cámara y dejar la vista en vivo corriendo en la pestaña **Cámara** (o la Prueba 1 en paralelo).
4. Pestaña **Prueba 3** → 3 h, muestreo 60 s → Iniciar prueba.
5. Al terminar revisar `prueba3-*/battery.csv` y `summary.txt`.

**Pasa si:** la batería no baja más de 1 % en 3 horas y la cámara sigue conectada todo el tiempo.

Anotar además el modelo del hub y si al conectar el cargador la cámara se desconecta (renegociación PD).

## Prueba 2 · Impresión por Wi-Fi directo sin diálogo

**Objetivo:** que la Selphy imprima un JPEG de 1200 x 1800 enviado desde la app, sin diálogo de Android,
sin recortar de más y con color fiel.

1. En la Selphy activar Wi-Fi en modo **conexión directa** (punto de acceso). Conectar la tablet a esa red;
   aceptar "mantener conexión sin internet".
2. Pestaña **Prueba 2** → Buscar impresoras (o escribir la IP de la Selphy, puerto 631, ruta `/ipp/print`).
3. **Consultar estado.** Guarda todos los atributos en `prueba2-*/attributes-*.txt`. Anotar:
   `document-format-supported` (¿incluye `image/jpeg`?), `media-supported`, `print-scaling-supported`.
4. Imprimir la **carta de prueba** con estas variantes y anotar el resultado de cada una:

   | # | Formato | Lienzo | Sin bordes | Escalado |
   | --- | --- | --- | --- | --- |
   | A | image/jpeg | 10x15 · 1200x1800 | sí | omitir |
   | B | image/jpeg | 100x148 · 1181x1748 | sí | omitir |
   | C | image/jpeg | 10x15 · 1200x1800 | sí | fill |
   | D | image/pwg-raster | 100x148 · 1181x1748 | sí | omitir |

   En la carta, los marcos a 1–5 mm del borde muestran cuánto recorta la impresora; los parches de color,
   la escala de grises y los tonos de piel muestran el color.
5. Imprimir la **última captura** (de la pestaña Cámara) con la mejor variante para revisar color en una foto real.
6. Probar errores (RF-15): quitar el papel, abrir la tapa del cartucho, apagar la impresora; tocar "Consultar
   estado" y anotar qué motivos (`printer-state-reasons`) reporta cada caso.

**Pasa si:** imprime sin diálogo, el trabajo se acepta en ≤ 5 s (RNF-04, columna `accepted_ms` de
`runs.csv`), el recorte es ≤ 2 mm por lado y el color es aceptable.

**Ojo:** el papel de la Selphy es postal (100 x 148 mm, proporción 1,48), no exactamente 10 x 15 cm (1,5).
Si la variante B recorta menos que la A, la plantilla del MVP debe usar un lienzo de 1181 x 1748 px.

## Registro de resultados

| Prueba | Fecha | Resultado | Notas |
| --- | --- | --- | --- |
| 1 | | | |
| 2 | | | |
| 3 | | | |

Si una prueba no pasa, ver el plan B en el ADR-001 (cámara) y en los requerimientos (impresión: servicio de
impresión de Android con diálogo).
