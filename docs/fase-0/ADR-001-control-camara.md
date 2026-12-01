# ADR-001 · Control de la cámara: PTP en Kotlin

- Estado: aceptada (a confirmar con la prueba 1)
- Fecha: 2026-11-30

## Contexto

Los requerimientos dejan dos caminos para controlar la Canon EOS T7i desde Android:

1. Implementar el protocolo PTP (ISO 15740) y las extensiones Canon EOS en Kotlin, sobre la API USB Host.
2. Compilar libgphoto2 para Android con el NDK y llamarla por JNI.

El booth solo necesita una parte pequeña del protocolo: abrir sesión, modo remoto, eventos, vista en vivo,
punto y disparo de autoenfoque, zoom de la vista en vivo, disparo, descarga y mantener la cámara encendida.
Son unas 18 operaciones.

## Decisión

Se implementa PTP en Kotlin (módulo `:camera`), usando el código de libgphoto2 (`camlibs/ptp2`) como
referencia para los códigos de operación, los eventos y el orden de las llamadas de Canon.

## Razones

- **Una sola cadena de herramientas.** libgphoto2 en Android arrastra libusb, libltdl y libexif compilados
  con el NDK, y libusb necesita envolver el descriptor de archivo que entrega `UsbManager`. Es trabajo de
  integración que no aporta al producto.
- **Pruebas sin cámara.** El transporte está detrás de `PtpTransport`, así que el ensamblado de
  contenedores, los paquetes de longitud cero y el análisis de eventos se prueban con JUnit (`PtpSessionTest`,
  `EosParsersTest`).
- **Control fino del hilo y los tiempos.** Todas las transacciones van por un hilo dedicado y un mutex, sin
  cruzar JNI; la vista en vivo, el autoenfoque y el disparo no se mezclan.
- **Licencia.** libgphoto2 es LGPL; enlazarla en un APK obliga a permitir reemplazar la biblioteca. Con
  Kotlin no hay esa obligación.
- **Diagnóstico.** El APK registra cada transacción con error y los eventos durante el autoenfoque, lo
  que permite ajustar los detalles no documentados de Canon con el equipo real.

## Riesgos y lo que valida la prueba 1

| Punto no documentado | Cómo lo maneja el APK |
| --- | --- |
| Valor del destino de captura (tablet = 4, SD = 2, SD + tablet = 6 sin verificar) | Ajuste "Destino de la foto"; por defecto SD + tablet, con paso automático a solo SD si la cámara rechaza el 6 |
| Parámetro de AF al presionar a fondo (`RemoteReleaseOn(3, 0/1)`) | Ajuste "AF al presionar a fondo" |
| Cómo reporta la T7i que no logró enfocar | Se registra el código de respuesta y los eventos `FocusInfoEx` (0xD1D3); sin imagen en 10 s se reporta como falla de enfoque |
| Coordenadas del punto de enfoque (`ZoomPosition`) | Espacio de 6000 x 4000 configurable en `CameraConfig` |
| Si la vista en vivo sigue activa después de disparar | Se reafirma la salida a PC después de cada captura |

## Plan B

Si la prueba 1 falla por el protocolo (no por el hardware), se prueba libgphoto2 con el NDK detrás de la
misma interfaz `CameraService` antes de pasar a la opción B de los requerimientos (mini PC con gphoto2).
