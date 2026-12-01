# Photo Booth ManuGrafias

App Android nativa (Kotlin + Jetpack Compose) de photo booth para la tablet Lenovo Idea Tab: controla una
Canon EOS T7i por USB, compone la foto con el marco del evento e imprime por Wi-Fi en una Canon Selphy
CP1500, todo offline y en modo kiosco. Los requerimientos del MVP están en
`Photo Booth ManuGrafias — Requerimientos MVP.md` (fuera del repo).

## Estado: fase 0 — pruebas de concepto

La fase 0 entrega un APK de prueba (`:poc`) que valida con el equipo real las tres suposiciones que sostienen
la arquitectura antes de escribir la app:

| Prueba | Qué valida | Pestaña del APK |
| --- | --- | --- |
| 1 | Vista en vivo, autoenfoque, disparo y descarga de la T7i por USB, 30 min sin cortes | Cámara · Prueba 1 |
| 2 | Impresión silenciosa por IPP en la Selphy sobre Wi-Fi directo (recorte y color) | Prueba 2 · Impresión |
| 3 | La tablet carga mientras la cámara usa el puerto USB-C (hub Power Delivery) | Prueba 3 · Batería |

El paso a paso y los criterios de salida están en [docs/fase-0/protocolo-pruebas.md](docs/fase-0/protocolo-pruebas.md);
la decisión de cómo controlar la cámara, en [docs/fase-0/ADR-001-control-camara.md](docs/fase-0/ADR-001-control-camara.md).

## Módulos

| Módulo | Contenido | Se reutiliza en la app |
| --- | --- | --- |
| `:camera` | `CameraService`, PTP sobre USB Host con extensiones Canon EOS, cámara simulada | Sí |
| `:printer` | `PrinterService`, cliente IPP propio, PWG Raster, descubrimiento mDNS, impresora simulada | Sí |
| `:poc` | APK de prueba de la fase 0: pantallas de prueba, métricas y CSV de resultados | No |

La cámara y la impresora quedan detrás de `CameraService` y `PrinterService` (RNF-16), cada una con una
versión simulada para desarrollar sin el equipo conectado (interruptor "Hardware simulado" en el APK).

## Compilar e instalar

Requisitos: JDK 17 y Android SDK (plataforma 35). Con Android Studio basta abrir la carpeta.

```bash
./gradlew test                 # pruebas JUnit de PTP, eventos EOS, IPP y PWG Raster
./gradlew :poc:assembleRelease # APK firmado con la llave de debug, listo para instalar
adb install -r poc/build/outputs/apk/release/poc-release.apk
```

Los resultados de cada prueba quedan en el almacenamiento de la app. En la barra inferior (visible en todas las pestañas), "Exportar resultados"
los empaqueta en un ZIP en `Descargas/PhotoBooth` (visible con la app Archivos) y permite compartirlo. Con depuración
USB también se pueden copiar con:

```bash
adb pull /sdcard/Android/data/com.manugrafias.photobooth.poc/files ./resultados-fase0
```

## Convenciones

- Código, nombres y comentarios en inglés; textos de la interfaz en español en `res/values/strings.xml`.
- `minSdk` 31 (Android 12), `targetSdk` 35 (Android 15).
