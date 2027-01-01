# Comic Events — Extensión para Futon

Extensión de Tachiyomi/Mihon para [Futon](https://github.com/AppFuton/Futon) que muestra eventos y series de cómics (Marvel, DC, Image, etc.) con su orden de lectura. Los números se leen desde [readcomicsonline.ru](https://readcomicsonline.ru).

## Qué hace

- Muestra 686 entradas navegables: 580 eventos/crossovers y 106 series populares.
- ~14,850 números organizados en órdenes de lectura.
- Para cada entrada, lista el orden de lectura completo como capítulos.
- Al abrir un capítulo, busca y muestra las páginas del número en readcomicsonline.ru.
- Filtra por editorial, género, tono y recepción.
- Ordena por popularidad, puntuación, año, nombre o cantidad de números.

## Instalar

1. En **Futon → Extensiones → Repositorios**, añade esta URL:

   ```
   https://simonmedinac-cmd.github.io/comic-events-futon/index.min.json
   ```

2. Busca "Comic Events" (idioma: inglés) en la lista de extensiones e instálala.

La primera vez que abras un número, Futon puede pedir que resuelvas el captcha de Cloudflare de readcomicsonline.ru: toca **Continuar**, complétalo y vuelve al capítulo.

## Construir

GitHub Actions prueba cada pull request y, al llegar un cambio a `main`, firma el APK y lo publica en la rama `repo`, que GitHub Pages sirve en la URL de arriba.

### Clave de firma

Android solo actualiza una app si el APK nuevo lleva la misma firma, así que la clave es siempre la misma. Se guarda en dos secretos del repositorio (**Settings → Secrets and variables → Actions**):

| Secreto | Contenido |
|---------|-----------|
| `KEYSTORE_BASE64` | El keystore en base64 (alias `extension`) |
| `KEYSTORE_PASSWORD` | Su contraseña |

Guarda una copia fuera de GitHub. Si se pierde, habrá que crear otra y todos tendrán que desinstalar y reinstalar la extensión:

```sh
keytool -genkeypair -keystore release.keystore -alias extension \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Comic Events Extension"
base64 -w0 release.keystore
```

### Construir localmente

```sh
./gradlew :app:testReleaseUnitTest :app:assembleRelease
```

Sin `KEYSTORE_FILE` (ruta relativa a `app/`) y `KEYSTORE_PASSWORD`, el APK sale sin firmar. Queda en `app/build/outputs/apk/release/`.

## Actualizar los datos

1. Copia tu `events.json` a `app/src/main/assets/events.json`.
2. Ejecuta `python3 tools/build_covers.py` para buscar las portadas de los eventos nuevos.
3. Sube `versionCode` y `versionName` en `app/build.gradle.kts`.
4. Lleva el cambio a `main`.

## Cómo funciona

1. Los eventos vienen de `events.json` y las portadas de `covers.json`, ambos incluidos en el APK.
2. Cada evento o serie se presenta como un manga y su orden de lectura como capítulos.
3. Al abrir un capítulo, la extensión busca la serie en readcomicsonline.ru. El sitio distingue los relanzamientos por año y no por volumen, así que elige la etapa que se publicaba en el año del evento.
4. Si no encuentra la serie o el número, muestra un error en vez de abrir otro cómic.

## Datos incluidos

| Tipo | Cantidad |
|------|----------|
| Eventos/crossovers | 580 |
| Series populares | 106 |
| Números totales | ~14,850 |
| Editoriales | Marvel, DC, Image, Dark Horse, Valiant, IDW, BOOM!, Dynamite |

Los datos se sincronizan desde [comic-events-finder](https://github.com/simonmedinac-cmd/comic-events-finder).

## Limitaciones

- No todos los números están en readcomicsonline.ru, sobre todo los de series antiguas.
- El sitio suele publicar los annuals dentro de la serie principal, con direcciones irregulares, y la extensión todavía no los encuentra ahí.
- Algunos eventos no tienen portada, sobre todo los de editoriales que no son Marvel ni DC.
- Los datos no se actualizan solos.

Las portadas se cargan desde los wikis de [Fandom](https://www.fandom.com/).
