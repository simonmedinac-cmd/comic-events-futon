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
   https://raw.githubusercontent.com/TU_USUARIO/comic-events-futon/repo/index.min.json
   ```

2. Busca "Comic Events" en la lista de extensiones e instálala.

## Construir

El APK se construye automáticamente con GitHub Actions al hacer push a `main`.
El workflow genera la clave de firma, compila el APK y lo publica en la rama `repo`.

### Construir localmente

```sh
# Generar clave de firma (solo la primera vez)
keytool -genkeypair -keystore app/release.keystore -alias extension \
  -keyalg RSA -keysize 2048 -validity 36500 \
  -storepass comicevents -keypass comicevents \
  -dname "CN=Comic Events Extension"

# Compilar
KEYSTORE_FILE=release.keystore KEYSTORE_PASSWORD=comicevents \
  KEY_ALIAS=extension KEY_PASSWORD=comicevents \
  ./gradlew :app:assembleRelease
```

El APK queda en `app/build/outputs/apk/release/`.

## Actualizar los datos

Copia tu `events.json` actualizado a `app/src/main/assets/events.json`, sube el cambio al versionCode en `app/build.gradle.kts` y haz push. GitHub Actions reconstruye el APK.

## Cómo funciona

1. Los datos vienen de `events.json` (~686 entradas), incluido en el APK.
2. Cada evento o serie se presenta como un manga con su descripción, personajes y metadatos.
3. El orden de lectura se muestra como capítulos numerados (~14,850 números en total).
4. Al leer un capítulo, la extensión construye la URL en readcomicsonline.ru y extrae las imágenes.
5. Si el slug directo no funciona, busca la serie en readcomicsonline.ru.

## Datos incluidos

| Tipo | Cantidad |
|------|----------|
| Eventos/crossovers | 580 |
| Series populares | 106 |
| Números totales | ~14,850 |
| Editoriales | Marvel, DC, Image, Dark Horse, Valiant, IDW, BOOM!, Dynamite |

Los datos se sincronizan desde [comic-events-finder](https://github.com/simonmedinac-cmd/comic-events-finder).

## Limitaciones

- Algunos nombres de series en `events.json` podrían no coincidir exactamente con los slugs en readcomicsonline.ru. La extensión intenta buscar automáticamente, pero puede fallar con series de nombre ambiguo.
- No todos los números estarán disponibles en readcomicsonline.ru.
- Los datos no se actualizan automáticamente; necesitas copiar un nuevo `events.json` y reconstruir.
