# Rediseño de la Biblioteca — Análisis y propuesta consensuada

Documento resultante de un debate en cinco rondas. Participaron tres agentes de base (Analista de flujo de datos, Diseñadora UX y Arquitecto de dominio) y un panel de UI de cuatro revisores (Visual, Accesibilidad, Microcopy y Abogado del diablo). Rutas relativas a `app/src/main/java/`.

## 1. Diagnóstico

### Causa raíz
Toda reproducción de un torrent nuevo pasa por `LibrarySession.commitPreparedDownload(directPlay = true)`. Esa función inserta un `DownloadEntry` en `UiState.library` y lo persiste (`webtor/app/LibrarySession.kt:1342-1368`). Las entradas de la rama provisional están en `:1303-1305`. Ninguna ruta las borra después:
- `drop(idle = true)` → `stop()` solo libera el engine (`:425-434`, `:1713-1771`).
- `finishPlayback` y `clearFileOnlyPlayback` no tocan la lista (`:437-455`).
- `confirmClearAll` se salta las entradas directPlay (`:2129`).
- `storage.clearStartupCaches` no tiene llamadores (`webtor/app/DownloadStorage.kt:231`), así que `.startup/<key>` también se acumula.

Rutas que disparan la inserción:
- `startDirectPlay` (`:1175`).
- `playPreparedFile` (`:1177`).
- Auto-play de QuickStream desde Catálogo y Search (`MainActivity.kt:1671`).

### Problemas de producto confirmados
- El botón "Reproducir ahora (sin guardar)" miente: sí guarda (`ui/explore/TorrentPrepareOverlay.kt:426`, `webtor/PrepareScreen.kt:114`).
- "Guardar" significa cosas distintas según la pantalla:
  - En `TorrentReleaseCard` abre la descarga (`:342-359`).
  - En el HUD y en Cast el chip dice "Descargar" y llama a `promoteDirectPlayToDownload` (`ui/player/CinemaPlayerHud.kt:188-214`, `ui/player/CastRemoteOverlay.kt:452-458`).
  - No existe "guardar sin descargar".
- La biblioteca equivale a "descargas del motor". Los filtros `ALL/ACTIVE/READY/NEEDS_ATTENTION` son estados de transferencia (`webtor/app/UiModels.kt:158-180`). Las tarjetas muestran velocidad y peers (`ui/library/GalleryLibraryScreen.kt:587-592`, `:657-683`).
- En el detalle, el bloque técnico va antes que la sinopsis (`ui/library/MediaDetailsScreen.kt:307-414`).
- **Bug de "visto"**:
  - `withPlaybackPosition` pone la posición a 0 cuando faltan menos de 3 s (`webtor/app/PlaybackLaunch.kt:76-81`).
  - `EpisodeUiItem.isWatched` exige ≥ 90 % (`ui/library/LibraryGalleryModels.kt:35-36`).
  - Consecuencia: un video terminado nunca figura como visto.
- La búsqueda está cableada pero sin UI: `onSearchQueryChange` nunca se usa (`GalleryLibraryScreen.kt:107`).
- `DeleteDialog` está en inglés (`webtor/app/DeleteDialog.kt:20-30`).
- `webtor/app/LibraryScreen.kt` es código muerto (sin llamadores).
- Los metadatos (póster, imdb id) no se persisten con la entrada. Solo viven en `cacheDir/metadata_cache`, con TTL de 7 días, y Android puede purgarlos (`org/cinito/online/metadata/MetadataRepository.kt:1217-1228`).

### Restricción técnica decisiva
La entrada **no puede salir de `library`**, porque todo el pipeline depende de ella:
- `runPreparePlay` (`:1831`).
- `recordPlaybackPosition` (`:1776`) y `maybePlayNext`.
- `PlaybackProvider.target` (`webtor/app/PlaybackProvider.kt:28`).
- La protección de Cast (`:3424`) y el idle-drop (`:3195-3214`).
- La propiedad del engine: `addTorrent`, `retryQuickPrepare` y `releasePreparedEngine` matan los engines que no están en la lista.
- La notificación de `PlayService`.

Por eso **"Biblioteca" pasa a ser una vista filtrada**, no la lista cruda.

## 2. Modelo de dominio (consenso)

Hay tres conceptos con nombre fijo:

| Concepto | Qué es | Fuente de verdad |
|---|---|---|
| **Mi lista** | Títulos guardados a mano (película o serie completa) | `SavedTitleStore` (nuevo) |
| **Historial** | Todo lo reproducido, de forma automática | `DownloadEntry.lastPlayedAt` |
| **Descargas** | Archivos en el teléfono | `DownloadEntry.directPlay == false` |

### Cambios de datos
```kotlin
// DownloadStorage.kt
data class LibraryMediaRef(val id: String?, val type: String?, val title: String,
                           val year: Int?, val posterUrl: String?, val season: Int?, val episode: Int?)
DownloadEntry += lastPlayedAt: Long? = null, media: LibraryMediaRef? = null
SavedFile     += completedAt: Long = 0L          // visto = completedAt > 0

// SavedTitleStore.kt (nuevo; SharedPreferences "saved_titles", JSON)
data class SavedTitle(val key: String,           // media.id (a nivel serie) ?: "bt:" + infohash
                      val mediaId: String?, val type: String?, val title: String,
                      val year: Int?, val posterUrl: String?, val savedAt: Long)
// upsert (conserva savedAt original), remove, rekey(old, new) con fusión, load → UiState.savedTitles
```

Todo lo demás **se deriva** con funciones puras en `UiModels.kt` y no lleva campos nuevos:
- `titleKey(entry)`.
- `continueRow()`: deduplicada por título, máximo 10, excluye `completedAt > 0`.
- `history()`: deduplicada, ordenada por `lastPlayedAt`.
- `downloads()`.
- `DownloadShelfState`: sale de `lifecycleState/complete/paused/error`.
- `watchedCount/totalEpisodes`.
- `lastSource(titleKey)`.

### Reglas
- **Reproducir**:
  - Crea o reutiliza la entrada en estado de **muestreo**: `lastPlayedAt == null`, invisible en la UI.
  - Solo fija `lastPlayedAt` al acumular 60 s reales (ver §2.1).
  - No toca Mi lista y no muestra el mensaje "Biblioteca".
- **Guardar** (`saveTitle`):
  - Hace upsert del `SavedTitle`. No toca el engine.
  - Se puede usar desde la ficha de catálogo aunque no haya fuente.
- **Descargar**:
  - `promoteDirectPlayToDownload` y `commitPreparedDownload(false)` hacen además el upsert del `SavedTitle`.
- **Quitar de Mi lista**: nunca toca archivos. Si estaba descargado, muestra el Snackbar "Sigue en Descargas · Deshacer".
- **Borrar descarga**: el título sigue en Mi lista. El diálogo dice: "Borrar descarga (2,3 GB). Seguirá en Mi lista."
- **Visto**:
  - Se marca al llegar al 90 %: `completedAt = now`.
  - El reseteo a 0 de los últimos 3 s se mantiene para que la reanudación funcione.
  - Marcar a mano visto o no visto escribe `completedAt`. No hace falta un override de tres estados.
- **Quitar de Seguir viendo**: pone la posición del bookmark a 0. El título sigue en Historial.
- **Quitar del historial**:
  - Persiste al instante `lastPlayedAt = null`, lo que ya oculta la entrada. "Deshacer" restaura el valor anterior.
  - Si es una entrada directPlay, `deleteBatch(eraseFiles = true)` corre **al recibir `SnackbarResult.Dismissed`** (o en `onStop`), nunca con un timer: con TalkBack el Snackbar dura más y Deshacer dejaría de funcionar. Si el proceso muere antes, el barrido al arrancar la borra por la misma regla. No hace falta `pendingRemoval`.
  - Si es una descarga, `lastPlayedAt = null` ya es el estado final.
  - Está deshabilitado mientras haya un lease activo o Cast en curso.
- **Tope del historial**: 100 entradas. `historyEvictionKeys` es una función pura y solo elige entradas que cumplan todo esto:
  - `directPlay`;
  - `engineId == null`;
  - `!controlsBusy()`;
  - `!isDeleting`;
  - fuera de leases y fuera de Cast;
  - **con key hex de 40-64** (ver riesgos).

  Borra la más antigua por `lastPlayedAt`, una o dos por commit. El subtítulo de Historial lo explica (ver §3).

### 2.1 Regla de muestreo de 60 s (ronda 4)

**Requisito del usuario:** una reproducción solo se conserva (Historial y Seguir viendo) si se vio al menos 60 s. Si se abandona antes, la entrada se borra y se cierran las conexiones para no seguir descargando. Los usuarios suelen probar varios videos o releases antes de quedarse con uno.

**Decisiones (consenso tras el debate; el moderador arbitró 3 desacuerdos):**

1. **Se mide el tiempo realmente reproducido, no la posición.** Con la posición, un salto a 30:00 seguido de salir conservaría un muestreo de 2 s.
   - El acumulador vive en memoria en `LibrarySession` y se alimenta desde `recordPlaybackPosition`, que reciben tanto el reproductor local como Cast.
   - Solo suma deltas positivos de posición con `0 < delta ≤ 10_000 ms`. Los seeks hacia delante o hacia atrás y las pausas suman 0 y solo reubican la última posición.
   - Cadencias verificadas:
     - Reproductor local: cada ≥3 s, solo con `exo.isPlaying` (`org/cinito/online/player/CinemaPlayerController.kt:428-431`).
     - Cast: cada ≥3 s (`org/cinito/online/cast/CastManager.kt:891-897`). En pausa el delta es 0.
   - El buffering inicial no reporta, así que no cuenta.
2. **El tiempo se acumula por entrada (infohash) y suma todos sus archivos.** La última posición se guarda por archivo. *Arbitraje: el Arquitecto proponía por archivo; la UX y el Analista, por entrada. Se elige por entrada porque es más simple y porque el umbral habla de "ese torrent".*
   - En un pack, ep1 durante 20 s más ep3 durante 50 s suman 70 s: se conserva. Seguir viendo apunta al último archivo.
   - Si cada episodio es un torrent distinto, cada uno necesita sus 60 s.
3. **Al llegar a 60 s se fija `lastPlayedAt = now` y se persiste en el acto.** `lastPlayedAt != null` es el único marcador de "calificada"; no hay campo nuevo.
   - Una entrada ya calificada nunca se borra por reabrirla 10 s.
   - `watchedMs` no se persiste: si el proceso muere antes de los 60 s, el barrido al arrancar descarta el muestreo, que es lo correcto.
4. **Las acciones explícitas califican al instante.** `＋ Mi lista` o "Descargar" desde el HUD o desde Cast fijan `lastPlayedAt = now`, y "Descargar" además pone `directPlay = false`.
   - Guardar desde la ficha del catálogo **no** rescata muestreos ya descartados; basta con que sobreviva el `SavedTitle`.
   - Enviar a Cast **no** califica por sí solo, porque probar en la TV sirve justo para comprobar el códec y el audio. El tiempo en Cast sí suma.
5. **Hook de salida: el conteo de `PlaybackLeases` para una key llega a 0, con 8 s de gracia.** *Arbitraje: el Arquitecto proponía `finishPlayback(uri)`. El Analista demostró por qué no sirve:*
   - Trabaja por URI, así que borraría la entrada si otro archivo de la misma key sigue reproduciéndose.
   - `switchPlaylistIndex` no lo llama (`org/cinito/online/MainActivity.kt:391-427`).
   - `startIntegratedPlayback` hace `finish(prev)` antes de `begin(new)` (`MainActivity.kt:276-281`), y el lease cae a 0 durante un instante.

   El lease cubre el HTTP local, cada descriptor del content provider (`webtor/app/PlaybackProvider.kt:75`) y Cast (`CastManager.kt:385,905`). `PlaybackLeases.onChanged` ya existe (`webtor/app/PlaybackLeases.kt:6`, `webtor/app/WebtorApp.kt:38`), pero no informa la key. `LibrarySession` debe comparar `activeKeys()` antes y después para detectar las keys que caen a 0. La gracia se cancela si la key se vuelve a adquirir, lo que también cubre el re-tap inmediato y el cambio de archivo.
6. **Descarte.** Al vencer la gracia se vuelve a evaluar `shouldDiscardOnExit`, dentro de `launchCommand` (serializado). Si se cumple:
   - Se ejecuta `deleteBatch(setOf(key), eraseFiles = true)`.
   - Eso hace `client.remove(id, destroyStore = true)`, borra `.startup/<key>`, escribe el tombstone, persiste y llama a `syncService` (`webtor/app/LibrarySession.kt:1592-1643`).
   - El resultado: cero conexiones, la notificación desaparece y no queda rastro en disco.
   - *Arbitraje: la UX proponía conservar unos 3 min la caché de arranque de los 2 últimos muestreos para abaratar un re-tap. Se descarta en el MVP porque el usuario pidió explícitamente borrar. Queda como opción de fase 2 si se mide que el re-buffer molesta.*
7. **Excepciones que impiden el descarte:**
   - `!directPlay`;
   - `lastPlayedAt != null`;
   - `isDeleting`;
   - lease activo;
   - `isEntryUsedByCast` (`LibrarySession.kt:3424`).

   PiP y reproducción en segundo plano retienen el lease, así que no cuentan como salida. La app en segundo plano y en pausa conserva el lease, y el `idleDropMinutes` actual libera el engine sin borrar.
8. **Barrido al arrancar.** En `start()`, después de `storage.load()` y antes de publicar (`LibrarySession.kt:164-179`). Descarta las entradas con `schema ≥ 2 && directPlay && lastPlayedAt == null`. Usa `retireTorrent` para que los snapshots no las resuciten. Al arrancar no hay leases ni Cast, y `DownloadRestore` nunca restaura entradas directPlay (`DownloadStorage.kt:110`).
9. **`cancelPrepare` usa la misma vía de descarte.** Hoy quita la entrada de memoria y llama a `client.remove`, pero no persiste, no escribe tombstone y no borra `.startup` (`LibrarySession.kt:1032-1061`). Si el proceso muere, la entrada reaparece.
10. **Reproductor externo.** No emite deltas; solo informa la posición final al volver (`MainActivity.kt:572-585`). Califica si `returnedAt - launchedAt ≥ 60 s` y además `posición ≥ 60 s`. Es una limitación documentada.
11. **Migración legacy.** Las entradas sin `schema` se tratan como calificadas (`lastPlayedAt = legacyQualifiedAt(entry) ?: addedAt`). El barrido nunca las toca, así que no se pierde el historial existente. El tope de 100 las irá expulsando.
12. **Sin ajuste en Configuración.** Sería configuración especulativa. La regla se explica arriba, en el subtítulo de Historial y en el estado vacío, nunca en un pie que nadie alcanza (§3). Si llegan quejas, en fase 2 se añade "Guardar todo lo reproducido".

**UX del muestreo:**
- Es silencioso: sin toast ni aviso de "conexiones cerradas".
- La señal visible es que la notificación del servicio desaparece al salir. Si se queda "Descargando…" colgada, es un bug de confianza.
- El chip de Descargas no cambia, porque un muestreo nunca fue una descarga.
- Opción de fase 2: un punto efímero "Probado" en la tarjeta del release durante la sesión, sin persistirlo.

**Funciones puras nuevas** (`webtor/app/HistoryQualification.kt`):
```kotlin
data class WatchAccumulator(val lastPositionByUri: Map<String, Long>, val watchedMs: Long)
fun accumulateWatch(prev: WatchAccumulator?, uri: String, positionMs: Long, maxDeltaMs: Long = 10_000): WatchAccumulator
fun qualifiesForHistory(acc: WatchAccumulator, thresholdMs: Long = 60_000): Boolean
fun externalPlaybackQualifies(launchedAtMs: Long, returnedAtMs: Long, positionMs: Long, thresholdMs: Long = 60_000): Boolean
fun shouldDiscardOnExit(entry: DownloadEntry, leased: Boolean, protectedByCast: Boolean): Boolean
fun legacyQualifiedAt(entry: DownloadEntry): Long?
fun startupSweepKeys(entries: List<DownloadEntry>): Set<String>
fun keysReleased(before: Set<String>, after: Set<String>): Set<String>
```

### 2.2 Ajustes de la ronda 5 (panel de UI y viabilidad del Arquitecto)

1. **Solo se descarta en salida voluntaria.** Lo propuso el Abogado del diablo: en torrent los cortes son lo normal, y castigar una caída de red como si fuera abandono frustra al usuario.
   - `finishPlayback(uri, reason: ExitReason = USER)` con `enum class ExitReason { USER, PLAYER_ERROR, CAST_ERROR, NETWORK, STALL }`. El motivo se guarda en memoria en `exitReasons[key]`.
   - Señales que ya existen:
     - `onPlayerError` deja `state.errorMessage` (`org/cinito/online/player/CinemaPlayerController.kt:597-603`).
     - `CastSessionState.errorMessage` (`cast/CastModels.kt:166`).
     - `_ui.value.networkAllowed` (`LibrarySession.kt:532`).
     - `entry.liveStatus()?.error` (`DownloadTelemetry.kt:4`).
     - Stall: salir con `isBuffering == true` (`CinemaPlayerController.kt:424`).
   - `closeIntegratedPlayback` (`MainActivity.kt:512`) arma el motivo con el estado del controller, y `LibrarySession` lo afina con la red y el engine.
   - Al vencer la gracia:
     - `USER` → `deleteBatch(erase = true)`, como en §2.1.6.
     - Cualquier otro motivo → solo `stop()` (`LibrarySession.kt:1713`). Las **conexiones se cierran igual**, que es lo que pidió el usuario, pero la entrada queda invisible y conserva `.startup` y la posición.
   - Si se reabre, retoma. Un timer en memoria de **30 min** la borra después; si el proceso muere, el barrido de arranque la borra. No se persiste nada nuevo.
   - **Obligatorio:** `continueWatchingTargets` (`UiModels.kt:194`) excluye las entradas `directPlay && lastPlayedAt == null`, para que las ocultas no aparezcan en Seguir viendo.
2. **Gracia de 30 s con TalkBack.** `LibrarySession.exitGraceMs: () -> Long` se inyecta desde `WebtorApp`, donde ya se cablean callbacks (`WebtorApp.kt:186-191`). Usa la función pura `exitGraceMs(touchExploration)`: 30 s con `AccessibilityManager.isTouchExplorationEnabled`, 8 s sin él. No acopla la sesión a la UI.
3. **Seguir viendo hace "Up Next" en series.**
   - `ContinueWatchingTarget` pasa a ser sellado: `Resume(entry, file) | Next(entry, file)`. `Search(titleKey, season, episode)` queda para fase 2, porque necesita la guía de episodios.
   - `upNext(group)` es pura y agrupa por `titleKey`:
     1. Toma el `(season, episode)` completado máximo (`completedAt > 0`) entre todas las releases del grupo.
     2. Busca el siguiente en cualquier entrada del grupo, con preferencia por la de `lastPlayedAt` más reciente.
   - `nextVideoAfter` (`LibrarySession.kt:3557`) hoy ordena por `naturalMediaKey(path)` y usa "faltan 3 s". Pasa a usar `completedAt`.
   - Excluir lo visto solo aplica a películas.
4. **"3/10 vistos"** cuenta pares `(season, episode)` únicos por `titleKey` entre releases. Si no se pueden parsear, cuenta por archivo.
5. **Contenido adulto: se deriva, no se persiste.** Persistir congelaría clasificaciones si cambia la regex (`search/SearchModels.kt:241-244`).
   - Para entradas: `isAdult(entry) = isAdultContent(entry.title, entry.media?.title)`. Para `SavedTitle`: `isAdultContent(title)`.
   - Las derivaciones `myList/history/continueRow/downloads` y los contadores reciben `hideAdult`.
   - Se quita el filtro ad hoc de `MainActivity.kt:1235-1243`, que solo cubría `library`.
   - *Arbitraje: la UX pedía persistir; prevalece el Arquitecto.*
6. **Write-back de metadatos.** `enrichLibraryMetadata` (`MainActivity.kt:526-545`) hoy solo llena un mapa en memoria y lanza un `async` por título sin límite. Se añade `session.attachMedia(key, LibraryMediaRef)` más `SavedTitleStore.rekey` al resolver, con concurrencia 4 y respetando `metadataLookupEnabled`. No se hace en `parseEntry`, que es síncrona y no debe tocar la red.
7. **Eventos tipados.**
   - `UiEvent.DownloadStarted(key, title)`, emitido en `LibrarySession.kt:1362,1484,1494`, sustituye la comparación de string de `MainActivity.kt:752`. Si el copy cambia, la acción "Ver" ya no desaparece en silencio.
   - `UiEvent.HistoryRemoved(keys)` alimenta el Snackbar de Deshacer.
8. **Página de filas (§3).** Solo cambia la UI; las derivaciones no cambian. Se les añade `limit` por fila.

### Identidad y reconciliación
- Si hay metadatos, la clave del título es `media.id` (imdb `tt…` o `jw:<id>`, `MetadataRepository.kt:104-117`). Si no, es `"bt:" + infohash`. **Nunca** se usa `lookupKey`: cambia si cambia el parser y deja títulos huérfanos.
- Las series se guardan a nivel serie (sin temporada ni episodio) para evitar duplicados por pack.
- Cuando los metadatos se resuelven más tarde (`MainActivity.kt:530-545`), se persiste `entry.media` y se llama a `SavedTitleStore.rekey("bt:" + key, mediaId)`, que fusiona con `savedAt = min` y el póster no nulo.
- El póster se persiste en el snapshot, porque la caché de metadatos es purgable.

### Migración (una vez, sin pérdida)
- `parseEntry` añade `"schema": 2`. Basta `has("savedAt")`/`has("lastPlayedAt")` para detectar entradas legacy. `JSONObject.put(k, null)` elimina la clave, y el código ya depende de eso (`DownloadStorage.kt:667,711`).
- **Descargas legacy** → upsert de `SavedTitle` con `savedAt = addedAt` (o `now` si `addedAt == 0`). La migración queda protegida por la pref `savedTitlesMigrated`.
- **directPlay legacy** → solo Historial, con `lastPlayedAt = max(bookmarkUpdatedAt) ?: addedAt`.
- `recoverFromMeta` (`DownloadStorage.kt:279-310`) debe rellenar los campos nuevos con defaults seguros.
- Se muestra una sola vez el banner que se puede cerrar: "Lo que ya habías visto ahora está en Historial" [Entendido].

## 3. Interfaz (revisada en la ronda 5 por el panel de UI)

### 3.1 Arquitectura: una página de filas, no segmentos
Biblioteca es la pestaña de arranque (`MainActivity.kt:696`, `MainTab.Library` por defecto), así que funciona como Inicio. Con 3 segmentos, la vista por defecto "Mi lista" salía vacía para quien solo hace streaming y justo después de la migración.

Por eso la raíz es **una página de filas condicionales**, como Netflix "Mi Netflix", YouTube "Tú" o Stremio. Las filas vacías se ocultan. Chips, orden y búsqueda viven solo en "Ver todo".

```
Raíz                                  Ver todo (Mi lista / Historial / Descargas)
┌─────────────────────────────────┐   ┌─────────────────────────────────┐
│ Biblioteca          ⬇•  📺  ＋  │   │ ← Mi lista              🔍  ⇅   │
│ Seguir viendo                   │   │ (Todo)(Películas)(Series)(Anime)│
│ ┌──────────⋮┐ ┌──────────⋮┐ →   │   │ ┌────⋮┐┌────⋮┐┌────⋮┐         │
│ │ backdrop  │ │ backdrop  │     │   │ │póst.││póst.││póst.│         │
│ │T2E6·Sig.  │ │quedan 23m │     │   │ │▔▔── ││  ✓  ││     │         │
│ └▔▔▔───────┘ └▔▔▔▔▔─────┘     │   │ └─────┘└─────┘└─────┘         │
│ Mi lista ›                      │   │ Dune    Shōgun  Alien           │
│ ┌───┐┌───┐┌───┐┌───┐ →          │   │ 2024    3/10    1979            │
│ Historial ›                     │   └─────────────────────────────────┘
│ ┌───┐┌───┐┌───┐ →               │   Historial (subtítulo arriba):
│ Descargas › (solo activas/error)│   "Se guarda lo que veas más de 1 min ·
└─────────────────────────────────┘    últimos 100"
```

- **Barra superior:** "Biblioteca" con `maxLines = 1` y `softWrap = false` (AGENTS.md §6). A la derecha, en este orden (§6): `CastTopBarActionButton(compact = true)` 📺, ⬇ con badge de descargas activas o con error, y ＋. Todos los botones miden 48 dp. ⬇ abre directamente Descargas › Ver todo.
  - Con fuente al 200 %, los iconos pasan a ⋮.
  - Se quitan el cambio de vista grid/lista, el icono de ordenar, el subtítulo "Tu biblioteca" (`GalleryLibraryScreen.kt:163-204,452-456`) y la línea de estado del motor. Esta última pasa a la cabecera de "Ver todo › Descargas".
- **Orden de las filas:**
  1. Seguir viendo.
  2. Mi lista ›.
  3. Historial ›.
  4. Descargas ›, solo si hay activas o con error.
- **Todo vacío:** "Lo que veas más de 1 min aparecerá aquí", con [Descubrir].
- **Ver todo:**
  - 🔍 en su barra superior. No hay FAB, porque chocaría con `ActiveCastMiniBar` y con la barra inferior.
  - Orden ⇅ con Añadido · Reciente · A-Z.
  - Chips `CinemaCompactPill` en `LazyRow` de una línea (no `FlowRow`): Todo · Películas · Series · Anime. En Descargas: Activas · Listas · Con errores.
- **Descargas › Ver todo** concentra la telemetría: estado del motor, "Libre: 18 GB", filas con %, ↓, peers, ETA y ⏸. Reutiliza la tarjeta de lista actual.

### 3.2 Tarjetas e iconografía
- **Glifos con un solo significado:**
  - `Bookmark` = Mi lista.
  - ✓ (`CheckCircle`) = visto.
  - ⬇ (`DownloadDone`) = descargado.
  - Descubrir hoy usa ✓ para "En biblioteca" (`DiscoverCatalogCards.kt:362-375`). Pasa a `Bookmark` cuando el título está en `SavedTitle`.
- **Póster:**
  - `CatalogPosterCard` (`DiscoverCatalogCards.kt:323`) con ratio 2:3 y radio 10.
  - En "Ver todo", grid `GridCells.Adaptive(100.dp)` con separación de 12 en ambos ejes: da 3 columnas a 360 dp. *Corregido en §6: con `Adaptive(108)` solo caben 2 columnas.* En las filas de la raíz el póster mide 108 dp. Hoy la Biblioteca usa 148.
  - Se quitan degradado, badge de estado, play rápido, píldora de audio y "Direct Play" (`GalleryLibraryScreen.kt:503-572`).
- **Un indicador como máximo:**
  - barra de progreso de 3dp en el borde inferior;
  - o ✓ / ⬇ en un disco `0xCC090A0F` con icono blanco, **arriba a la izquierda** (`TopStart`, padding 6, como `CatalogPosterCard`). El ⋮ va arriba a la derecha (`TopEnd`), con 32 dp visibles y 48 táctiles; así no chocan (§6).

  Nunca se usa rojo `Primary` sobre la imagen: tiene contraste insuficiente sobre pósters claros.
- **Texto:**
  - Título en `bodySmall` Medium, 2 líneas.
  - Línea contextual en `labelSmall.tabular()` con color `TextSecondary` y `maxLines = 2`: "2024 · Película" | "Serie · 3/10 vistos" | "T2 E5 · quedan 23 min".
- **Seguir viendo:**
  - Tarjeta backdrop 16:9 con `fillParentMaxWidth(0.8f).widthIn(max = 320.dp)`.
  - El ⋮ **no** va sobre la imagen. Va en un pie bajo el backdrop: `Row(Column(weight 1f){título; línea}, ⋮ 48)`. Así queda junto al título al que afecta (§6).
  - Radio 12 y `CardScrim`.
  - Título en `titleMedium` y línea en `bodySmall.tabular()`.
  - Barra de 3dp `Primary` sobre `SurfaceBright`.
  - En series hace "Up Next" (§2.2.3): "T2 E6 · Siguiente".
- **⋮ visible de 48dp en cada tarjeta** y `semantics { customActions }`. El long-press es solo un atajo, con `onLongClickLabel = "Más opciones"`. Se rechazó la ✕ sobre la tarjeta porque ✕ más ⋮ es ruido.
- **Menú ⋮ (bottom sheet).** Las acciones de borrado van al final y separadas:
  - Quitar de Seguir viendo.
  - Agregar a / Quitar de Mi lista.
  - Marcar como visto / no visto.
  - Ver detalles.
  - ─
  - Quitar del historial.
  - Borrar descarga.
- **Tokens:** `CinemaColors` y `MaterialTheme.shapes`. Hoy esos tokens no se usan y hay 16 radios escritos a mano: 10 para pósters y chips, 12 para Seguir viendo, 14 para tarjetas y 6 para badges. Se añade `CinemaScrims` para unificar los degradados. Los temas, los colores dinámicos y `GaleTheme` no se llaman, así que se ignoran.

### 3.3 Detalle (`MediaDetailsScreen`)
- **Cabecera:** igual que la ficha de catálogo (`CatalogDetailsScreen.kt:298-376`): atrás con círculo oscuro de 44dp, borde 0.14 en el póster y los mismos degradados.
  - Altura con `heightIn(min = …)`, no fija, para que funcione al 200 % y en apaisado.
  - Metadatos en `TextSecondary`; solo la ★ va en dorado.
- **Botón principal:** `heightIn(min = CinemaSizes.buttonPrimary)` (48 dp), ancho completo, color `Primary`. El orden de bloques es el canónico de §6.2.
  - Texto: "Reproducir" | "Continuar T2 E5" | "Buscar fuente".
  - "quedan 23 min" va debajo, en `bodySmall`.
  - Con Cast activo: "Continuar en TV · T2 E5".
  - "Buscar fuente" abre la búsqueda filtrada por título, año y T/E. Falta verificar que `ExploreCoordinator` lo admita.
- **Fila de 48 dp** con [Mi lista] y [Desde el inicio], ambos con `weight(1f)`. Cuando está guardado, `PrimaryMuted`, borde `Primary` y `Bookmark` relleno.
- **Sinopsis y episodios.** El episodio "siguiente" se marca con texto, no solo con color.
- **Tarjeta colapsada "Archivo y calidad"** (`AnimatedVisibility`): `VerifiedTracksCard`, tamaño, torrent, subtítulos y Pausar/Archivos/Borrar descarga. Fuera de ella, una sola línea "Descargando 42 % ›".

### 3.4 Dónde va cada acción
- **Ficha de catálogo:** `Bookmark` Mi lista siempre visible, junto a "Reproducir". "Ver ahora" se elimina.
- **`TorrentReleaseCard`:** "Guardar" pasa a ser **"Descargar"** (`:359`).
- **PrepareOverlay:** "Reproducir" / "Descargar en el teléfono".
- **HUD y overlay de Cast:** `Bookmark` para Mi lista. "Descargar" va al menú ⋮. Se quitan las descripciones duplicadas (`CinemaPlayerHud.kt:203,208,229,234`).

### 3.5 Glosario y microcopy
Glosario cerrado:

| Concepto | Término | Notas |
|---|---|---|
| Títulos guardados | **Mi lista** | Nunca "Guardados": "Guardar" ya significó descargar. |
| Lo visto | **Historial** | Al orden se le llama "Reciente". |
| Archivos en el teléfono | **Descargas** / **Descargar** | |
| Iniciar | **Reproducir** | |
| Retomar contenido | **Continuar** | "Reanudar" solo para descargas en pausa. |
| Sin fuente | **Buscar fuente** | |
| Sacar de una lista | **Quitar** | |
| Borrar archivos | **Borrar** | **"Eliminar" no se usa nunca.** |

Textos actuales que violan el glosario (corregir en el MVP):
- `TorrentReleaseCard.kt:219,359`.
- `CinemaPlayerHud.kt:203,229,234`.
- `CastRemoteOverlay.kt:464`.
- `CatalogDetailsScreen.kt:73,491,558`.
- `TorrentPrepareOverlay.kt:426`.
- `PrepareScreen.kt:114`.
- `MediaDetailsScreen.kt:291,410`.
- `GalleryLibraryScreen.kt:176-179,413,453,520`.
- `DeleteDialog.kt:20-45` (está en inglés).
- Mensajes en inglés de `LibrarySession.kt:392,433,602,645,1645,2151`.

Microcopy:
- **Snackbars:**
  - "Agregado a Mi lista": no hace falta; basta la animación.
  - "Quitado de Mi lista · Deshacer".
  - "Quitado de Mi lista. Sigue en Descargas · Deshacer".
  - "Quitado del historial · Deshacer" (`SnackbarDuration.Long`).
  - "Descarga iniciada · Ver".
  - "Descarga borrada · 2,3 GB liberados".
- **Diálogo:** "¿Borrar descarga?" / "Se liberarán 2,3 GB. Seguirá en Mi lista." / [Cancelar] [Borrar].
- **Estados vacíos en Ver todo:**
  - Mi lista: "Guarda películas y series para verlas después" [Explorar].
  - Historial: "Lo que veas más de 1 min aparecerá aquí".
  - Descargas: "Descarga algo para verlo sin conexión" [Explorar].

**`strings.xml`:** hoy solo contiene `app_name` y no hay ningún `stringResource`. Se crea solo con los textos nuevos o tocados de Biblioteca. Migrar toda la app queda fuera de alcance.

### 3.6 Accesibilidad (obligatorio en el MVP)
1. **Tarjetas con `semantics(mergeDescendants = true)`**: la imagen lleva `contentDescription = null` y el estado va en `stateDescription`.
   - Valores del estado: "Visto al 40 %, quedan 23 minutos" | "Visto" | "Descargado, disponible sin conexión" | "Descargando, 42 %".
   - Las barras de progreso también llevan `stateDescription`.
2. **Tarjeta de Seguir viendo:**
   - Descripción: "Continuar {Título}, temporada 2 episodio 5, quedan 23 minutos".
   - `onClickLabel = "Continuar"`.
   - `customActions` con "Quitar de Seguir viendo" y las demás opciones de ⋮.
3. **Toggle de Mi lista:** `Modifier.toggleable(role = Role.Switch)` con la etiqueta "Mi lista" y `stateDescription` "Añadido" o "No añadido".
4. **"Buscar fuente":** `onClickLabel = "Buscar fuentes para {Título}"`.
5. **Targets de ≥48dp:**
   - Hoy hay de 40dp en la cabecera (`GalleryLibraryScreen.kt:164,197,212`).
   - El Cast compacto mide 38dp (`ui/player/CastDeviceSheet.kt:107`).
   - El play del póster mide 40dp.
   - El volumen de Cast mide 36dp (`CastRemoteOverlay.kt:503,534`).
   - El chip de pistas mide unos 20dp (`MediaDetailsScreen.kt:~645`).
6. **Estado nunca solo por color**: el badge rojo, verde o rosa y el episodio "siguiente" con solo borde.
7. **Regla de 60 s visible arriba:** subtítulo de Historial y estado vacío. Gracia de 30 s con TalkBack (§2.2.2).
8. **Pendiente de verificar en dispositivo:** fuente al 200 %, apaisado, contraste del indicador sobre pósters claros y duración real del Snackbar con TalkBack.

### 3.7 Movimiento
- Fade de 150 ms al navegar a "Ver todo". Cada pantalla conserva su scroll.
- `＋ Mi lista`: `Bookmark` pasa a relleno con escala 1 → 1,2 → 1 en unos 200 ms y háptica `CONFIRM` (fallback `TextHandleMove`; falta verificar el `minSdk`).
- Una tarjeta nueva en Seguir viendo aparece con `animateItem()` una sola vez. Un muestreo de menos de 60 s no mueve nada.
- Sin swipe para quitar (choca con el gesto atrás predictivo) y sin pull-to-refresh (los datos son locales y reactivos).
- Todo respeta `reducedEffects` (`UiModels.kt:72`).

### Fase 2 (fuera del MVP)
- "Buscar T2E6" en Up Next cuando el episodio no está en el pack.
- Etiqueta efímera "Reanudar 0:50" o "Probado" en la tarjeta del release.
- Caché de arranque de 3 min para muestreos (§2.1.6).
- Filtro de estado (Sin ver / En curso / Vistos).
- Historial agrupado por Hoy / Esta semana / Anteriores.
- Multiselección y barra de almacenamiento en Descargas.
- `bytesOnDisk` exacto.
- Orden por Año.
- Detalle a dos paneles en `WindowWidthSizeClass.Expanded`.

## 4. Riesgos verificados y mitigaciones

| # | Riesgo | Evidencia | Mitigación |
|---|---|---|---|
| 1 | La eviction de una key no hex lanza excepción en `deleteStartupCache`. La entrada queda en ERROR con "Could not remove". | `DownloadStorage.kt:226`, key de respaldo `engineId` en `LibrarySession.kt:1277`, `:1627-1637` | Filtrar las keys no hex en `historyEvictionKeys`. |
| 2 | Un replay durante `isDeleting` falla en silencio. | `runPreparePlay` devuelve null (`LibrarySession.kt:1832`), `openSearchResult` encuentra la entrada (`MainActivity.kt:1655`) | Excluir `isDeleting` en `openSearchResult` y/o esperar como hace `addTorrent` (`:2594-2598`). |
| 3 | `media` queda null en Search, AddSheet, ChooseFiles, magnet externo, `.torrent` y pending magnet. | `MainActivity.kt:1335-1350,1480,1680,1850,1861`, `LibrarySession.kt:1225` | Fallback obligatorio: `MediaTitleParser` más `resolveForParsedTitle` (`MainActivity.kt:526-546`), con clave `bt:` y luego `rekey`. Leer `quickStreamTarget` antes de que se ponga a null (`:1397`). |
| 4 | La rama de archivo completo de `runPreparePlay` no persiste `lastPlayedAt`. | `LibrarySession.kt:1842-1852` | Persistir también en esa rama. |
| 5 | Invariantes de Cast y lifecycle. | AGENTS.md §3.5 | Solo se descartan muestreos sin calificar, nunca con lease ni Cast activos. El idle-drop no cambia. La eviction excluye Cast y leases. |
| 6 | El lease cae a 0 un instante al cambiar de archivo en la misma key: sin gracia se borra la entrada en uso. | `MainActivity.kt:276-281`, `:309-315` | Gracia de 8 s que se cancela si la key se vuelve a adquirir. Opcional: invertir a `begin(new)` antes de `finish(prev)`. |
| 7 | Una TV que para sola o se apaga quizá no limpie `activeSourceUri`, y el lease de Cast quedaría retenido para siempre. **Sin verificar.** | `CastManager.kt:728-814` | Observar `castManager.session`. Si no está conectada, liberar el lease. El barrido al arrancar cubre el peor caso. |
| 8 | `cancelPrepare` no persiste, no escribe tombstone y no borra `.startup`. | `LibrarySession.kt:1032-1061` | Usar la vía de descarte común. |
| 9 | No está verificado si `client.remove` corta los readers HTTP que están a mitad de lectura. Las peticiones nuevas reciben 404. | `engine-rs/crates/wt-engine/src/stream_http.rs:257,335` | El descarte solo corre sin lease, es decir, sin reproductor abierto. Verificarlo en el dispositivo. |
| 10 | Volver a tocar un muestreo descartado obliga a repetir metadatos y buffering. | decisión §2.1.6 | Aceptado por pedido explícito. La gracia de 8 s cubre el re-tap inmediato. Caché de 3 min como opción de fase 2. |

## 5. Plan de implementación

AGENTS.md §4 pide congelar contratos y repartir listas de archivos disjuntas.

1. **Fase 0 (se congela primero)**:
   - `DownloadStorage.kt`: `LibraryMediaRef`, `lastPlayedAt`, `completedAt`, schema 2 y migración.
   - `SavedTitleStore.kt`, nuevo.
   - Firmas de las derivaciones en `UiModels.kt`.
2. **Dominio**: `DownloadStorage.kt`, `SavedTitleStore.kt`, `UiModels.kt`, `PlaybackLaunch.kt` y sus tests.
3. **Sesión**: `LibrarySession.kt` y `HistoryQualification.kt` (nuevo).
   - `saveTitle/unsaveTitle`, `markWatched`, `removeFromContinue`, `removeFromHistory`, `clearHistory`.
   - Eviction después del commit.
   - Acumulador de 60 s en `recordPlaybackPosition`, que fija `lastPlayedAt` al calificar; esto incluye la rama de archivo completo de `runPreparePlay`.
   - Detección de leases liberados con 8 s de gracia, descarte con `deleteBatch`, barrido en `start()` y `cancelPrepare` por la vía común.
   - Guardar o descargar desde el HUD o Cast fija `lastPlayedAt`.
   - En `WebtorApp.kt`, el callback de `PlaybackLeases` notifica a la sesión.
   - Propagación de `media` por `startQuickStream` → `QuickStreamTarget` → `provisional` (`:1279`).
4. **UI**:
   - `MainActivity.kt`.
   - `GalleryLibraryScreen.kt`, `LibraryGalleryModels.kt`, `MediaDetailsScreen.kt`.
   - `CatalogDetailsScreen.kt`, `TorrentReleaseCard.kt`, `TorrentPrepareOverlay.kt`, `PrepareScreen.kt`.
   - `CinemaPlayerHud.kt`, `CastRemoteOverlay.kt`, `DeleteDialog.kt`.
   - `DiscoverCatalogCards.kt`: ✓ pasa a `Bookmark`.
   - `ui/theme/CinemaTheme.kt`: `CinemaScrims` y uso de `shapes`.
   - Nueva pantalla "Ver todo".
   - `res/values/strings.xml`: solo los textos de Biblioteca.
   - En `MainActivity.kt`:
     - consumir `UiEvent.DownloadStarted/HistoryRemoved`;
     - pasar `ExitReason` en `closeIntegratedPlayback`;
     - write-back `attachMedia` con concurrencia 4;
     - quitar el filtro adulto ad hoc.
5. Ejecutar `./gradlew testDebugUnitTest` una sola vez, después de integrar.

### Tests JVM (`app/src/test/java/webtor/app/`)
- `LibraryMembershipTest`:
  - roundtrip de `lastPlayedAt`, `media` y `completedAt`;
  - migración legacy de descargas y de directPlay;
  - `recoverFromMeta` con defaults.
- `SavedTitleStoreTest`: upsert que conserva `savedAt`, `rekey` con fusión y migración idempotente.
- `LibraryShelfTest`:
  - pertenencia a cada vista y deduplicación por título;
  - Seguir viendo excluye lo visto;
  - una descarga quitada de Mi lista sigue en Descargas.
- `HistoryEvictionTest`: tope respetado; nunca toca leases, Cast, `engineId != null`, `controlsBusy`, `isDeleting` ni keys no hex.
- `PlaybackLaunchTest`: al 90 % fija `completedAt`; en los últimos 3 s la posición vuelve a 0.
- `HistoryQualificationTest`:
  - 20 bookmarks de 3 s califican;
  - un salto a 30 min suma 0, igual que un salto hacia atrás o una pausa;
  - en un pack, la suma entre archivos califica;
  - el umbral del reproductor externo;
  - `keysReleased` detecta solo las keys que caen a 0.
- `DiscardOnExitTest`:
  - No descarta si la entrada está calificada, en Cast, con lease, promovida a descarga o con `isDeleting`.
  - `ExitReason` distinto de `USER` solo hace `stop()` y la deja oculta, no la borra.
  - `exitGraceMs(touchExploration)` devuelve 30 s o 8 s.
  - `startupSweepKeys` solo elige entradas `schema 2` no calificadas, nunca legacy.
- `UpNextTest`:
  - Película vista: sale de la fila.
  - Serie con T2E5 completado y T2E6 en el pack: `Next(T2E6)`.
  - Dos releases del mismo título se deduplican.
  - "3/10" cuenta pares `(season, episode)` únicos.
  - Las entradas `directPlay && lastPlayedAt == null` nunca aparecen.
- `AdultFilterTest`: `hideAdult` cubre `myList`, `history`, `continueRow`, `downloads` y los contadores, y evalúa tanto `entry.title` como `media.title`.
- Extender `DirectPlayTest`, `DownloadRestoreTest` e `IdleDirectPlayTest`.

### Prueba manual en dispositivo (regla de 60 s)
1. Probar el release A durante 20 s y salir. Comprobar que desaparece la notificación, que A no figura en Historial y que no queda `.startup/<key>`.
2. Probar A durante 70 s y salir. Comprobar que A figura en Historial y en Seguir viendo.
3. En un pack, ver ep1 durante 20 s y saltar a ep3. Comprobar que la entrada no se borra durante el cambio.
4. Probar A durante 10 s y pulsar `＋ Mi lista`. Comprobar que se conserva.
5. Enviar a Cast durante 30 s, cerrar el reproductor local y seguir en la TV. Comprobar que no se borra mientras Cast reproduce.
6. Matar el proceso durante un muestreo de 20 s. Al reabrir, comprobar que no aparece.
7. A los 40 s, cortar el Wi-Fi o forzar un error del reproductor y salir. Comprobar que la notificación desaparece (conexiones cerradas). Al reabrir antes de 30 min, debe retomar en 0:40. Pasados 30 min, ya no queda rastro.
8. Con TalkBack: quitar un título del historial y esperar a que cierre el Snackbar. "Deshacer" debe funcionar mientras esté visible. Recorrer una tarjeta y verificar que se anuncian el estado y las acciones de ⋮.

## 6. Auditoría de agrupación, orden y espacio (ronda 6)

Auditaron cinco agentes: Biblioteca raíz, Detalle, Fuentes y preparación, Reproductor/Cast, y un sistema de espaciado transversal que normalizó los hallazgos de los otros cuatro. Los anchos marcados "est." son estimaciones a 360×800 dp. **Nada se ha medido en dispositivo.**

### 6.0 Diagnóstico transversal
- **No hay tokens de espaciado.**
  - Hay 261 `padding(` y más de 1.400 literales `.dp` en 25 archivos.
  - `padding` usa 21 valores distintos, `spacedBy` 12 y `RoundedCornerShape` 16.
  - Cola de valores raros: 3, 5, 7, 9, 11, 14, 18, 22.
  - Los que más literales concentran: `CinemaPlayerHud.kt` (139), `CastRemoteOverlay.kt` (134) y `CatalogDetailsScreen.kt` (112).
- **El margen lateral no es único.**
  - Lo dominante es 16.
  - Las cabeceras van a 18: `GalleryLibraryScreen.kt:138,249`, `SearchScreen.kt:236,435,475`. Quedan 2 dp desalineadas con la rejilla.
  - `PrepareScreen.kt:96,192` usa 20 y `TorrentFilesScreen.kt:584,590` usa 14.
- **Espacio insuficiente.**
  - Hay 64 `.height(N.dp)` fijos frente a solo 18 `heightIn(min=)`.
  - Unos 50 `Text` recortan sin `TextOverflow.Ellipsis` (132 `maxLines` y solo 80 `Ellipsis`).
  - `MiddleEllipsis` no se usa nunca.
- **Patrón de separación de contexto.** Las acciones aparecen lejos del objeto sobre el que actúan, la telemetría lejos de lo que mide y los atributos comparables repartidos en zonas distintas. Los detalles van en las tablas de abajo.

### 6.1 Biblioteca (código actual)
| `ruta:línea` (`GalleryLibraryScreen.kt` salvo indicación) | Problema | Corrección |
|---|---|---|
| :138, :222, :249, :268 | Borde izquierdo 18/16/18/16 y borde derecho de la cabecera a 10. | Eje único `screen` = 16. Cabecera con `end = 4` y botones de 48. |
| :161-212, `ui/player/CastDeviceSheet.kt:107` | Botones de 40/40/38/40 con `spacedBy(2)`. Al título "Biblioteca" le quedan unos 160 dp (est.). | Botones de 48 con `spacedBy(0)`. Ordenar y vista salen de la barra. |
| :151-157 | La telemetría del motor está bajo el título, lejos de las descargas que describe. | Moverla a la cabecera de Descargas › Ver todo. |
| :164 | El botón Ordenar está en la barra y afecta al grid, que está tres bloques más abajo. | Ponerlo en la cabecera de la sección que ordena. |
| :341, :451-456 | "Tu biblioteca" vive dentro de `ContinueWatchingCarousel`: si el carrusel se oculta, el título desaparece. Tiene 24 arriba y 14 o 10 abajo. | Hacerlo un `item` propio: `lg` arriba, `xs` abajo. |
| :347 | El `LazyRow` va dentro de un padding de 16, así que las tarjetas se cortan a 16 del borde. | Contenedor sin padding horizontal; `LazyRow(contentPadding = PaddingValues(horizontal = 16.dp))`. |
| :362, :404-439 | Backdrop de 248×139,5. El play de 44 centrado deja 1,75 dp hasta el texto, y a 130 % de fuente se solapan unos 9 dp (cálculo). | Quitar el play central: toda la tarjeta ya es clicable. |
| :552, :561 | Píldora a `bottom 8` y play a `bottom 6`. A la píldora le quedan unos 98 dp con `maxLines 1`. | Quitar los overlays (§3.2). |
| :583 | `minLines = 2` separa la línea contextual 23 dp de un título de una sola línea. | `maxLines = 2` sin `minLines`. Aplicar lo mismo en `CatalogPosterCard` (`DiscoverCatalogCards.kt:420`). |
| :594 | "2024 · 12 ep. · ↓ 1,2 MB/s" mide unos 160 dp en una celda de 138, así que se corta la velocidad (est.). | Quitar la velocidad del póster. |
| :624-698 | La fila de descarga lleva acciones de 2×48 sin `weight` y deja unos 120 dp a la telemetría. Pausa y Play usan el mismo `PlayArrow`. El ⏸ sigue visible con la descarga completa. | ⏸/▶ junto a la barra y solo si no está completa. Telemetría con `maxLines 2`. |
| :771 | La columna está centrada pero el cuerpo queda alineado a la izquierda. | `textAlign = TextAlign.Center`. |

**Ajustes ya aplicados a §3:**
- Indicador en `TopStart` y ⋮ en `TopEnd`.
- ⋮ de Seguir viendo en el pie, junto al título.
- Barra en orden 📺 ⬇ ＋.
- Grid `Adaptive(100)` con 12/12.
- Backdrop con `fillParentMaxWidth(0.8f).widthIn(max = 320.dp)`.

**Ver todo:**
- El subtítulo de Historial va justo bajo la barra (`xxs`), **antes** de los chips, para no separar los chips del grid que filtran.
- La cabecera "Mi lista ›" es clicable entera con `heightIn(min = 48.dp)`.

### 6.2 Detalle (`MediaDetailsScreen` y `CatalogDetailsScreen`)
**Orden canónico común** (hoy los dos difieren):
1. **Hero:** póster, título, título original, metadatos con el tipo y géneros. Es la identidad.
2. **Botón primario y línea de contexto:** "quedan 23 min" o "Selección automática". La acción va pegada a lo que describe.
3. **Fila secundaria de 48:** [Mi lista] más [Desde el inicio] o [Elegir archivos].
4. **Línea de estado de una fila:** "Descargando 42 % ›" o "En tu biblioteca · T2E5 ›".
5. **Sinopsis:** 3 líneas con `animateContentSize`.
6. **Episodios:** el selector seguido de su lista. Título "Episodios" en las dos pantallas.
7. **Bloque técnico al final:** "Archivo y calidad" en Media y "Fuentes" en Catalog. Lo destructivo queda último.

| `ruta:línea` | Problema | Corrección |
|---|---|---|
| `MediaDetailsScreen.kt:267-433` | Un solo `item` con `spacedBy(10)` mezcla primario, swarm, pistas, Pausar/Archivos, sinopsis y torrent. La sinopsis queda a 300 dp o más del título (est.). | Separarlo según el orden canónico. Swarm, `VerifiedTracksCard`, subtítulos y Pausar/Archivos/Borrar van a "Archivo y calidad". |
| `MediaDetailsScreen.kt:383-412` vs `:308` | Pausar/Archivos/Eliminar quedan separados del swarm que controlan por `VerifiedTracksCard`. | Juntarlos en el mismo bloque. |
| `MediaDetailsScreen.kt:354-365` y `VerifiedTracksCard.kt:786` | Los subtítulos aparecen dos veces. | Un solo lugar: "Archivo y calidad". |
| `MediaDetailsScreen.kt:436-438` | Entre secciones hay 16 y el espacio interno es 10: las secciones no se distinguen. | Entre secciones `sectionDetail` = 32. |
| `MediaDetailsScreen.kt:677-685` | La barra de progreso del episodio va debajo del panel de pistas, que al desplegarse la aleja de su fila. | Barra de 3 dp superpuesta en el borde inferior de la miniatura, como `CatalogDetailsScreen.kt:1085-1092`. |
| `MediaDetailsScreen.kt:578-588` | Título de episodio y `rawFileName` sin `maxLines`. | 2 y 1 líneas con elipsis. |
| `MediaDetailsScreen.kt:166-171`, `:230-240` | Botón atrás sin fondo. Metadatos en dorado y sin tipo. | Botón atrás circular de 44 como Catalog. Metadatos en `TextSecondary`, con la ★ dorada y el tipo. |
| `MediaDetailsScreen.kt:131`, `CatalogDetailsScreen.kt:299` | Hero con altura fija de 290/296. Al 200 % el texto se monta sobre el botón atrás (est.). | `heightIn(min = 296.dp)` y el texto en una `Column`. |
| `VerifiedTracksCard.kt:612` | `$fileName` dentro de un mensaje con `maxLines=2` se come el mensaje. | Quitar `$fileName`. |
| `VerifiedTracksCard.kt:681-730` | Al título le quedan unos 170 dp con `maxLines=1` (est.). | Insignia a la línea del subtítulo; botón de refresco de 48. |
| `CatalogDetailsScreen.kt:457-546` | La sinopsis va antes del CTA: título→botón unos 90 dp (est.). | CTA primero. |
| `CatalogDetailsScreen.kt:470-532` | La tarjeta "Disponible en tu biblioteca" trae su propio botón relleno de 44 encima del CTA de 50: dos primarios. | Un solo primario ("Continuar T2 E5"). La tarjeta se reduce a una línea de estado. |
| `CatalogDetailsScreen.kt:589-595` | "Selección automática" con `maxLines=1` y 4-5 datos. | `maxLines=2`, a `xxs` del botón. |
| `CatalogDetailsScreen.kt:713-848` | La cabecera de fuentes lleva título + "Mover ↑" + "Probar 3/5" + Ordenar + Refrescar, y al título le quedan unos 70 dp (est.). | Las pruebas de enjambre y "Mover ↑" pasan a una segunda fila con los chips de idioma. |
| `CatalogDetailsScreen.kt:867-880` | La barra de búsqueda queda lejos de "Consultando x/y" (`:730`). | Justo bajo el subtítulo, a `xxs`. |

### 6.3 Fuentes y preparación
La raíz del problema está en `TorrentReleaseCard`. Idioma y seeders van arriba (`:161-246`), el nombre en medio y tamaño y calidad abajo, tras un divisor (`:302-326`). Lo que el usuario compara está en tres zonas distintas, y no hay un botón Reproducir visible: lo es toda la tarjeta (`:131-132`).

**Anatomía canónica de la tarjeta de release:**
```
┌──────────────────────────────────────────────┐ padding sm 12
│ [1080p] [🔊 Latino] [CC Esp]   ● Óptimo ↑42 │ A: badges 24, LazyRow de 1 línea
│ 4,2 GB · x265 · HDR · T1E3        ✓↓2,1MB/s │ B: tabular, maxLines 1 + Ellipsis
│ The.Movie.2024.1080p.WEB…LATINO.x265.mkv    │ C: maxLines 1, MiddleEllipsis
│ [▶ Reproducir]   [⬇ Descargar]   🎧   ⋮     │ D: compacto 40 (táctil 48)
└──────────────────────────────────────────────┘ A–C a xxs 4; C→D a sm 12
```
- **Orden fijo de atributos:**
  - Fila A: calidad → audio → subtítulos, con veredicto y seeders a la derecha.
  - Fila B: tamaño → códec/HDR → episodio, con velocidad medida a la derecha.
  - "+18" y "En biblioteca" van al final de la fila A.
- **Fila D:**
  - "Reproducir" es el primario.
  - "Descargar" es tonal.
  - El botón de audio baja a un icono de 32, porque hoy pesa igual que "Guardar" (`VerifiedTracksCard.kt:440-446`).
  - El ⋮ contiene "Elegir archivos" y "Probar".
- **Nombre del torrent:** hoy no tiene límite (`:268`), y su comentario de `:255` dice "Untruncated". Pasa a 1 línea con elipsis central, y el nombre completo se ve al expandir.
- **`cleanTitle`:** en búsqueda se repite en cada tarjeta (`:260`). Mostrarlo solo si difiere de la consulta.
- **`SwarmTelemetryCluster`:** no tiene `weight` y desplaza el `FlowRow` de idioma a unos 110 dp (est.). Pasa a la fila B con texto corto ("◐ 12 sin flujo").
- **Tarjeta muerta:** hoy aplica `alpha(0.58f)` a todo, incluidas las acciones (`:135`). Atenuar solo el contenido; "Reintentar" queda a alpha 1.

**Overlay de preparación (`QuickStreamSheet`):**
```
Título (maxLines 2)                         T1E3
[1080p] [Latino] 4,2 GB · ↑42            ← contexto del release (hoy no aparece)
━━━━━━━━━━━━━━━ indeterminado
Buscando fuentes…
↑42 fuentes · 3 conectadas · ↓1,2 MB/s · 8 s
[ Probar otra fuente ]  ← primario: sirve para comparar rápido
Elegir archivos          ← TextButton
```
- Se quita el "Cancelar" duplicado: hoy "Cancelar" y "Elegir otra fuente" llaman a la misma `onCancel` (`TorrentPrepareOverlay.kt:188,243,250-269`).
- Glosario único de enjambre: "↑N fuentes · N conectadas". Hoy alternan "↑N", "fuentes reportadas", "conectados" y "peers" (`:213,497,587`, Card `:679`).
- Chips de selección en `LazyRow`: hoy ocupan unos 380 dp en 324 disponibles y saltan a dos líneas (`:612-624`, est.).
- El tamaño va dentro del botón: "Descargar 4,2 GB". Hoy el tamaño está en la cabecera de la lista y el botón en la barra inferior (`:570` frente a `:399-456`).

**Listas de archivos (`PrepareScreen`, `ChooseFilesOverlay` y `TorrentFilesScreen`):**
- El nombre usa hoy `maxLines` 3, ilimitado y 2 según la pantalla. Unificar en 2.
- La segunda línea, fija: "tipo · tamaño · estado". Hoy el tamaño llega hasta cuatro líneas después del nombre (`TorrentFilesScreen.kt:710-760`).
- ▶ de 48 al final de la fila del nombre. Hoy ocupa una fila propia de 36 (`:827-846`).
- "Detener streaming", Pausar y borrar salen de la TopAppBar (`:185-207`) y van bajo el estado en `DownloadSummary` (`:415-432`).
- El espacio libre va en la barra inferior, junto a la acción. Hoy está en la cabecera en una pantalla y en el pie en otra (`PrepareScreen.kt:199` frente a `TorrentPrepareOverlay.kt:400`).

### 6.4 Reproductor y Cast
Se respetan las reglas de AGENTS.md §6: fondo opaco `0xFF0B0D12`, consumo de eventos en la raíz, guarda de `scrubbingVol`, scrub desactivado con `durationMs <= 0L` y bloqueo de audio sin `NativeSwitch`.

| `ruta:línea` | Problema | Corrección |
|---|---|---|
| `CinemaPlayerHud.kt:129-268` | En vertical, cuatro botones de 48 más el chip "Descargar" (unos 105) dejan unos 35 dp al título (est.). | Chip → `Bookmark` 48 + ⋮ 48. PiP pasa a ⋮ en vertical. El título queda en unos 140 dp. |
| `CinemaPlayerHud.kt:165-182` | La telemetría no tiene `weight` y el episodio sí: se recorta "T1E3" antes que "↓ MB/s". | El episodio sin `weight`; la telemetría con `weight(1f, false)` y elipsis. |
| `CinemaPlayerScreen.kt:739-830`, `:408-420` | En vertical el HUD se ancla a la pantalla y el vídeo FIT queda centrado: título y timeline quedan a unos 298 dp del vídeo (est.). | Anclar las barras a los bordes del viewport del vídeo. |
| `CinemaPlayerHud.kt:494-545` | La fila de acciones mide unos 620 dp en 332 disponibles. "Bloquear" va primero y "Episodios" sexto, oculto por un scroll invisible. | Orden: Audio · Subs · Episodios. Velocidad, Pantalla y Bloquear van al final o a ⋮. |
| `CinemaPlayerHud.kt:259-268` | Rotar está arriba a la derecha, lejos de la timeline. | Abajo a la derecha, en la fila de acciones. |
| `CinemaPlayerHud.kt:282-285` | El transporte con anterior y siguiente ocupa 328 de 328: margen 0. | Separación `lg` 24. Ocultar ⏮/⏭ si el ancho es menor de 340 (quedan en la hoja de Episodios). |
| `CinemaPlayerTimeline.kt:125` | `minWidth = 38`: "1:23:45" mide unos 46 y la pista salta al pasar la hora. | `widthIn(min = CinemaSizes.timelineTimeMinWidth)` (52). |
| `CinemaPlayerHud.kt:414-463` | Buffering y "Omitir intro" comparten fila. | Buffering a la izquierda, sobre la timeline; Omitir intro sola, a la derecha. |
| `CastRemoteOverlay.kt:672-706` vs `:364` | La timeline está fija abajo y el transporte va dentro del scroll: los separan 280 dp o más. | Dock fijo con timeline, transporte y volumen. |
| `CastRemoteOverlay.kt:454-468` | "Descargar" se mezcla con Audio/Subs. "En biblioteca" es un chip con `onClick = {}` que no hace nada. | Descargar va a ⋮. El chip falso se elimina. |
| `CastRemoteOverlay.kt:472-540`, `:364-408` | Volumen detrás de los chips. Mute 40, −/+ 36 con separación de 4. ⏮/⏭ miden 46. | Volumen en el dock. Todo a 48 con `spacedBy` `xs`. |
| `CastRemoteOverlay.kt:249-266` | El círculo TV de 68 empuja el transporte bajo el pliegue en apaisado. | Con media activa, 40 o nada. |
| `CastRemoteOverlay.kt:634-668` | "Ver en teléfono" (primario) queda entre "Detener" y "Desconectar" (destructivo) con 8 de separación. | Orden: primario → Detener → `md` 16 → Desconectar. |
| `CastRemoteOverlay.kt:197-198` | Los insets valen 0 porque `CinemaPlayerScreen.kt:229` oculta las systemBars: la cabecera queda a 10 dp del punch-hole. | `windowInsetsPadding(WindowInsets.safeDrawing)` después de `background` y `pointerInput`. |
| `CastDeviceSheet.kt:838-886` | La mini barra muestra "modo · 12:34" sin duración. La ✕ queda a 10 de play. | Barra de progreso de 2 dp, "12:34 / 45:00" y la ✕ a `md` 16. |

**Zonificación del HUD:**
```
Apaisado                                           Vertical (barras pegadas al vídeo)
[←] Título · T1E3 · ↓2MB/s       [🔖][📺][PiP][⋮]   [←] Título (~140dp)   [🔖][📺][⋮]
         [⏮] [↺10] ( ▶ ) [10↻] [⏭]                 T1E3 · ↓2MB/s
  buffering…                       [Omitir intro]   ┌──── vídeo 16:9 ────┐
0:12:03 ━━━━━━━━━●────────────────── -1:32:10       │ [↺10] ( ▶ ) [10↻]  │
[🔒][Audio·ES][Subs·ES][Velocidad][Pantalla][Episodios] [⛶]  └────────────────────┘
                                                    0:12 ━━━━●────── 45:00
                                                    [Audio][Subs][Episodios]   [⛶]
```
- El `Bookmark` va pegado al título: Mi lista se refiere al título, no al dispositivo.
- El ⋮ contiene "Descargar", que cambia a "Descargando 42 %" o "En Descargas ✓". En vertical contiene además PiP, Velocidad, Pantalla y Bloquear.
- **Cast en vertical:**
  - Arriba, con scroll: identidad (Sala · protocolo), título con 🔖 a la derecha, pistas y Episodios, D-pad plegado y acciones de sesión.
  - Abajo, un dock fijo: timeline, transporte y volumen.
  - En apaisado son dos paneles.

### 6.5 Insets (regla única, verificada leyendo código)
- **Hechos:**
  - `MainActivity.kt` tiene 0 `navigationBarsPadding`/`windowInsetsPadding`/`enableEdgeToEdge`.
  - `targetSdk = 36` (`app/build.gradle.kts:50`) obliga a edge-to-edge en Android 15+.
  - En los hosts secundarios (`MainActivity.kt:975,998,1070,1139`, `Column { Box(weight); ActiveCastMiniBar }`), la mini barra queda **bajo la barra de gestos**.
  - `CatalogDetailsScreen.kt:292` aplica `navigationBarsPadding()` y deja un hueco encima de la mini barra en vez de protegerla. Los `Scaffold` de `TorrentFilesScreen`, `SettingsScreen` y `PrepareScreen` producen el mismo hueco.
  - `MediaDetailsScreen` no aplica ningún inset inferior.
  - Las pestañas están bien: `NavigationBar` consume el inset (`MainActivity.kt:1152-1162`).
- **Regla:** el inset inferior de `navigationBars` lo consume **siempre el host**, nunca la pantalla.
  - Los hosts secundarios llevan `.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))` debajo de la mini barra, más `consumeWindowInsets`.
  - Se quita `CatalogDetailsScreen.kt:292`.
  - Los `Scaffold` alojados en esos hosts usan `contentWindowInsets = WindowInsets.statusBars`.
  - Las pantallas solo gestionan `statusBars`.
  - Overlays a pantalla completa con systemBars ocultas: `safeDrawing`.

### 6.6 Escala y tokens (archivo nuevo `ui/theme/CinemaSpacing.kt`)
**Regla de proximidad:**
- Entre líneas del mismo bloque de texto: `hair`/`xxs`.
- Dentro de un componente: `xxs`–`xs`.
- Entre hermanos de un grupo: `xs`–`sm`.
- Entre grupos: `md`.
- Entre secciones: `lg` en listas y `xl` en detalle.

El espacio entre secciones es al menos el doble del mayor hueco interno, y una cabecera queda a la mitad o menos de su contenido de lo que la separa de la sección anterior.

| Propuesto por los auditores | Token | Motivo |
|---|---|---|
| 2 (título→original, título→contexto) | `hair` | Líneas del mismo bloque. |
| 4 (título→metadatos, subtítulo, cabecera de 48→contenido, primario→contexto) | `xxs` | El contexto pertenece al botón. La cabecera de 48 ya aporta aire. |
| 6 | desaparece: `xs` entre elementos y `xxs` entre líneas | |
| 8 (metadatos→géneros, episodios, chips, volumen) | `xs` | Hermanos. |
| 10 (gap de pósters, antes de acciones) | `sm` 12 | |
| 12 (selector, subbloques, contexto→fila secundaria) | `sm` | |
| 14/12 (padding de tarjeta de release) | `sm` 12 uniforme | |
| 16 (primario, panel, antes de destructivo, ✕ de mini barra) | `md` | Entre grupos; aísla lo destructivo. |
| 20 (fila secundaria→contenido) y 28 (secciones de detalle) | `xl` 32 | En detalle el mayor hueco interno es 16. |
| 24 (filas de Biblioteca, transporte, inferior de listas) | `lg` | En la Biblioteca el mayor hueco interno es 12. |
| `end = 4` en barras | `screenEndWithIconButton` | Excepción con nombre: el icono de 24 queda alineado a 16. |

```kotlin
package org.cinito.online.ui.theme
import androidx.compose.ui.unit.dp

object CinemaSpacing {
    val hair = 2.dp; val xxs = 4.dp; val xs = 8.dp; val sm = 12.dp
    val md = 16.dp; val lg = 24.dp; val xl = 32.dp; val xxl = 48.dp
    val screen = md                    // margen lateral único
    val screenEndWithIconButton = 4.dp // screen - inset de IconButton (12)
    val section = lg                   // listas; detalle usa sectionDetail
    val sectionDetail = xl
    val listBottom = lg                // los insets los pone el host (§6.5)
    val fabClearance = 88.dp
}

object CinemaSizes {
    val touchMin = 48.dp; val rowTwoLine = 56.dp; val rowHeader = 48.dp
    val buttonPrimary = 48.dp; val buttonCompact = 40.dp
    val badge = 24.dp; val chip = 32.dp
    val posterRow = 108.dp; val posterGridMin = 100.dp
    val backdropMaxWidth = 320.dp; const val backdropFraction = 0.8f
    val timelineTimeMinWidth = 52.dp
}
```
- **Radios (`CinemaRadius`):** `sm` 8, `md` 12, `lg` 16, `xl` 24 y `pill`. `CinemaShapes` (`CinemaTheme.kt:101-106`) se alinea a esta escala. Excepción: los pósters y chips usan 10 por herencia de `CatalogPosterCard` (§3.2).
- **Botón compacto de 40:** solo vale con `heightIn(min = 40.dp)`, nunca con `.height(40.dp)`, y con unos 4 dp libres alrededor para que Compose amplíe la zona táctil a 48. Pendiente de verificar con Accessibility Scanner.
- **Badges:** 24, no clicables. Un chip clicable mide 32 visibles dentro de 48 táctiles, como `CinemaCompactPill` (`CinemaComponents.kt:155,162`).

### 6.7 Reglas de "espacio suficiente"
1. **Nunca** usar `.height(N.dp)` fijo en contenedores con texto o en botones con texto: usar `heightIn(min = …)`. Hoy hay que cambiar:
   - `CatalogDetailsScreen.kt:515`
   - `TorrentPrepareOverlay.kt:241,481,484`
   - `SearchScreen.kt:594`
   - `DiscoverScreen.kt:523`
   - `MediaDetailsScreen.kt:278,389`
   - `PrepareScreen.kt:157`
   - `TorrentFilesScreen.kt:833` (que además mide 36)

   Se aceptan alturas fijas en imágenes de cabecera de 216 dp.
2. Todo `Text` dentro de un `Row` con iconos o botones lleva `weight(1f)` o `weight(1f, fill = false)`.
3. **Texto, según el tipo:**
   - títulos: 2 líneas con `Ellipsis`;
   - metadatos, chips y badges: 1 línea con `Ellipsis`;
   - cuerpo: 3 líneas con "ver más".
   - **Nunca** usar `maxLines` sin `overflow`.
4. **Nombres de torrent y archivo:**
   - en tarjetas, 1 línea con `TextOverflow.MiddleEllipsis` para conservar `…S01E02…1080p.mkv`;
   - en filas de archivo, 2 líneas;
   - el nombre completo, al hacer pulsación larga o en el detalle.
   - `MiddleEllipsis` necesita Compose 1.8, que debería venir con el BOM `2025.05.00` (`app/build.gradle.kts:137`). **Sin compilar.** Si falla: 1 línea con `Ellipsis`.

### 6.8 Plan de migración
1. Crear `ui/theme/CinemaSpacing.kt` sin tocar nada más.
2. Corregir los insets de los hosts secundarios (§6.5). Es un fallo funcional en Android 15+, así que va primero.
3. Migrar la Biblioteca con un PR por archivo y capturas de antes y después en el emulador:
   - `GalleryLibraryScreen.kt` (76 literales)
   - `MediaDetailsScreen.kt` (61)
   - `VerifiedTracksCard.kt` (73)
   - `TorrentFilesScreen.kt` (67)
4. Sustituir de forma mecánica solo los valores exactos de la escala (4, 8, 12, 16, 24, 32). Los raros (3, 5, 6, 7, 9, 10, 11, 14, 18, 20, 22, 28) se deciden a mano con la tabla de §6.6.
5. Después, Search, Discover, detalle y Settings. El reproductor y Cast al final, con las reglas de AGENTS.md §6.
6. **Test de trinquete JVM** (barato, sin módulo de Lint):
   - Lee `ui/library/*.kt` y falla si aparece `\b(3|5|6|7|9|10|11|13|14|15|18|20|22|28)\.dp` o si el número de literales `.dp` supera una línea base.
   - Corre con el `./gradlew testDebugUnitTest` existente.
   - La lista de carpetas vigiladas se amplía en cada PR.

**Pendiente de verificar en dispositivo:**
- anchos de texto estimados;
- solape al 130 % y al 200 % de fuente;
- punch-hole y barra de gestos en Android 15+;
- ampliación táctil de los botones de 36-40;
- que `MiddleEllipsis` compile.

## 7. Estrategia de implementación con subagentes (1 responsabilidad por agente)

### 7.1 Principios
1. **Una responsabilidad por agente.** Cada agente entrega un solo resultado verificable. Si una responsabilidad abarca varios archivos, el agente es dueño de todos ellos durante su ola.
2. **Propiedad exclusiva de archivos por ola** (AGENTS.md §4). En una misma ola, dos agentes nunca escriben el mismo archivo. Los archivos calientes se trabajan en **cadena secuencial**: un agente por eslabón, en orden fijo. Son estos:
   - `LibrarySession.kt` (3.609 líneas)
   - `MainActivity.kt` (2.164)
   - `UiModels.kt`
3. **Primero se congelan los contratos.** La Ola 1 crea tipos, firmas y tokens. Las olas siguientes solo los consumen. Si un agente necesita cambiar un contrato, **no lo edita**: se lo pide al orquestador, que reasigna el cambio al dueño.
4. **Ficha de Gradle.** Solo un agente a la vez ejecuta `./gradlew`, y es el que tiene la ficha (AGENTS.md §4.3). El orquestador la asigna. Los agentes de carriles paralelos no compilan; los valida la puerta de su ola.
5. **Puertas entre olas.** Tras cada ola, un agente de puerta ejecuta `./gradlew :app:compileDebugKotlin testDebugUnitTest`. Los fallos vuelven al agente dueño del archivo por `SendMessage`, porque sigue siendo direccionable. No se abre la ola siguiente con la puerta en rojo.
6. **La lógica nueva va en archivos nuevos y puros.** Así se paraleliza y se prueba en JVM sin tocar los archivos calientes. Los eslabones de las cadenas solo conectan.
7. **Prohibido para todo agente:**
   - hacer commits;
   - tocar archivos fuera de su lista;
   - borrar comentarios ajenos;
   - romper las invariantes de AGENTS.md §3.

   Solo el orquestador hace commit, uno por ola, en la rama de trabajo y con aprobación del usuario.

### 7.2 Precondiciones (Ola 0, antes de lanzar)
- **Estado del repositorio:** el árbol tiene **56 archivos modificados o staged sobre `main`**, ajenos a este rediseño. Antes de empezar hay que consolidarlos (commit propio o stash). **Lo decide el usuario.**
- **Rama:** crear `feat/library-redesign` desde ese estado, siguiendo GitHub Flow (CONTRIBUTING).
- **A0. Línea base:** ejecutar una vez `./gradlew testDebugUnitTest` y registrar qué tests fallan ya, para no atribuirlos al rediseño.

### 7.3 Olas y agentes
Formato: **ID · responsabilidad** — archivos de escritura → criterio de aceptación.

**Ola 1 · Contratos (paralela, archivos disjuntos)**
- **C1 · Persistencia de `DownloadEntry`.** Escribe `webtor/app/DownloadStorage.kt` y `LibraryMembershipTest`.
  - Añade `LibraryMediaRef`, `lastPlayedAt`, `SavedFile.completedAt`, `"schema": 2`, la migración legacy (§2.1.11) y los defaults en `recoverFromMeta`.
  - Aceptación: roundtrip y migración verdes.
- **C2 · `SavedTitleStore`.** Escribe `webtor/app/SavedTitleStore.kt` (nuevo) y `SavedTitleStoreTest`.
  - Implementa `upsert` (conserva `savedAt`), `remove`, `rekey` con fusión y la migración idempotente `savedTitlesMigrated`.
- **C3 · Tokens de layout.** Escribe `ui/theme/CinemaSpacing.kt` (nuevo) y alinea `CinemaShapes` en `ui/theme/CinemaTheme.kt`.
  - Aceptación: el bloque de §6.6 compila y no cambia ningún uso existente.
- **C4 · Textos.** Escribe `res/values/strings.xml`.
  - Crea todas las claves del glosario y del microcopy de §3.5, con nombres estables (`library_my_list`, `snackbar_removed_history`…).
- **C5 · Tipos compartidos de sesión/UI.** Escribe `webtor/app/UiModels.kt` (solo tipos) y `webtor/app/LibraryContracts.kt` (nuevo):
  - `QuickStreamTarget.media`;
  - `UiEvent.DownloadStarted/HistoryRemoved`;
  - `ExitReason`;
  - `ContinueWatchingTarget` sellado (`Resume | Next`), movido a `LibraryContracts.kt`;
  - firmas de las derivaciones con cuerpo `TODO()`.
- **M1 · Insets de los hosts secundarios** (§6.5). Escribe `MainActivity.kt` (solo `:975,998,1070,1139`) y quita `CatalogDetailsScreen.kt:292`.
  - Aceptación: en un emulador con API 35 la mini barra no queda bajo la barra de gestos.
- **G1 · Puerta.** Tiene la ficha de Gradle: compila y corre los tests.

**Ola 2 · Lógica pura (paralela; un archivo nuevo más su test cada uno)**
- **L1 · Calificación y salida.** `HistoryQualification.kt` + `HistoryQualificationTest` + `DiscardOnExitTest`.
  - Funciones: `accumulateWatch`, `qualifiesForHistory`, `externalPlaybackQualifies`, `shouldDiscardOnExit`, `startupSweepKeys`, `keysReleased`, `exitGraceMs`, `legacyQualifiedAt`.
- **L2 · Derivaciones de filas.** `webtor/app/LibraryShelves.kt` + `LibraryShelfTest` + `AdultFilterTest`.
  - Funciones: `titleKey`, `myList`, `history`, `downloads`, `continueRow` (excluye `directPlay && lastPlayedAt == null`), `hideAdult`, `limit` y `watchedCount` por pares únicos.
  - Escribe también los cuerpos de las firmas de C5 en `UiModels.kt`.
- **L3 · Up Next.** `webtor/app/UpNext.kt` + `UpNextTest` (§2.2.3).
- **L4 · Tope del historial.** `webtor/app/HistoryEviction.kt` + `HistoryEvictionTest`. Incluye el filtro de keys no hex (riesgo 1).
- **L5 · Visto al 90 %.** `webtor/app/PlaybackLaunch.kt` + `PlaybackLaunchTest`. Fija `completedAt` y mantiene el reseteo de los últimos 3 s.
- **L6 · Trinquete de espaciado.** `app/src/test/.../SpacingRatchetTest.kt` (§6.8.6), con línea base actual en `ui/library/`.
- **G2 · Puerta.**

**Ola 3 · Dos carriles en paralelo**

*Carril S (secuencial, tiene la ficha de Gradle; cada eslabón compila y corre sus tests):*
- **S1 · Acumulador de 60 s.** `LibrarySession.kt`: `recordPlaybackPosition` y la rama de archivo completo de `runPreparePlay`. Usa L1.
- **S2 · Descarte por salida.** `LibrarySession.kt`: diff de leases con `keysReleased`, gracia, `exitReasons`, `deleteBatch` frente a `stop()` y TTL de 30 min. `cancelPrepare` pasa a la vía común.
- **S3 · Barrido de arranque.** `LibrarySession.kt` `start()`, usando `startupSweepKeys` y `retireTorrent`.
- **S4 · Acciones de membresía.** `LibrarySession.kt`: `saveTitle/unsaveTitle`, `markWatched`, `removeFromContinue`, `removeFromHistory` (persistencia inmediata y `deleteBatch` al recibir Dismissed) y `clearHistory`. Además, Descargar y Mi lista desde el HUD califican y hacen upsert. Usa C2.
- **S5 · Eviction.** `LibrarySession.kt`: `historyEvictionKeys` después del commit (`:1368`). Usa L4.
- **S6 · Propagación de `media`.** `LibrarySession.kt`: `startQuickStream` → `provisional` (`:1279`, se lee antes de `:1397`), API `attachMedia` y `rekey`.
- **S7 · Eventos tipados.** `LibrarySession.kt`: emite `DownloadStarted` (`:1362,1484,1494`) y `HistoryRemoved`.
- **S8 · Siguiente episodio.** `LibrarySession.kt`: `nextVideoAfter` (`:3557`) pasa a usar `completedAt`.
- **S9 · Re-tap durante `isDeleting`.** `LibrarySession.kt`: `runPreparePlay` espera como `addTorrent` (`:2594-2598`) en lugar de devolver null en silencio.
- **S10 · Mensajes en español.** `LibrarySession.kt:392,433,602,645,1645,2151`.
- **W1 · Cableado de la app.** `webtor/app/WebtorApp.kt`: el callback de `PlaybackLeases` notifica a la sesión, y se inyecta `exitGraceMs` con `AccessibilityManager`.

*Carril U-a (paralelo, sin Gradle; componentes sin dependencias de la cadena):*
- **U3 · Tarjetas de la Biblioteca.** `ui/library/LibraryCards.kt` (nuevo): póster con indicador `TopStart` y ⋮ `TopEnd`, tarjeta Seguir viendo con ⋮ en el pie, bottom sheet ⋮, `semantics`/`customActions`/`stateDescription` (§3.2, §3.6) y tokens de C3.
- **U14 · Póster compartido de Descubrir.** `ui/discover/DiscoverCatalogCards.kt`: ✓ pasa a `Bookmark` y el título usa `maxLines = 2` sin `minLines` (`:420`).
- **U15 · Diálogo de borrado.** `webtor/app/DeleteDialog.kt`: copy de §3.5 y tamaño liberado.
- **U5 · Tarjeta de pistas.** `ui/library/VerifiedTracksCard.kt` (§6.2: `:612`, `:681-730`).
- **U7 · Tarjeta de release.** `ui/explore/TorrentReleaseCard.kt`: anatomía de §6.3, Reproducir como primario y "Descargar".
- **U8 · Overlay de preparación.** `ui/explore/TorrentPrepareOverlay.kt`: `QuickStreamSheet` con contexto, "Probar otra fuente" como primario y el tamaño en el botón.
- **U9 · Listas de archivos.** `webtor/app/PrepareScreen.kt` y `webtor/app/TorrentFilesScreen.kt`: anatomía de fila, acciones bajo `DownloadSummary` y `heightIn`.
- **U10 · Zonificación del HUD.** `ui/player/CinemaPlayerHud.kt` y `ui/player/CinemaPlayerTimeline.kt` (§6.4). Expone los parámetros `onToggleMyList`/`isInMyList` y ⋮.
- **U12 · Control remoto Cast.** `ui/player/CastRemoteOverlay.kt`: dock fijo, `safeDrawing`, 🔖, Descargar en ⋮ y quitar el chip falso. Respeta las invariantes de AGENTS.md §6.
- **U13 · Mini barra y botón Cast.** `ui/player/CastDeviceSheet.kt`: progreso, ✕ a 16 y botón Cast compacto de 48.
- **U17 · Alineación de Descubrir y Búsqueda.** `ui/search/SearchScreen.kt` y `ui/discover/DiscoverScreen.kt`: márgenes de 18 a 16 y `heightIn` (§6.7.1).
- **G3 · Puerta.**

**Ola 4 · Pantallas y conexión**

*Carril U-b (paralelo, sin Gradle):*
- **U1 · Raíz de la Biblioteca.** `ui/library/GalleryLibraryScreen.kt`: página de filas (§3.1), barra 📺 ⬇ ＋, filas vacías ocultas, `LazyRow` de borde a borde y estado vacío. Usa U3 y L2.
- **U2 · Ver todo.** `ui/library/LibrarySeeAllScreen.kt` (nuevo): grid `Adaptive(100)`, chips en `LazyRow`, 🔍, orden, subtítulo de Historial y telemetría de Descargas.
- **U4 · Detalle de Biblioteca.** `ui/library/MediaDetailsScreen.kt`: orden canónico de §6.2, "Archivo y calidad", `heightIn` del hero y botón Mi lista.
- **U6 · Ficha de catálogo.** `ui/explore/CatalogDetailsScreen.kt`: CTA antes de la sinopsis, un solo primario, Bookmark, cabecera de fuentes en dos filas y búsqueda bajo el subtítulo.
- **U11 · Pantalla del reproductor.** `ui/player/CinemaPlayerScreen.kt`: anclaje al viewport en vertical y conexión de los parámetros de U10.

*Carril M (secuencial, después de S; tiene la ficha de Gradle):*
- **M2 · Motivo de salida.** `MainActivity.kt` `closeIntegratedPlayback`: `ExitReason` desde el controller, más los timestamps del reproductor externo (§2.1.10).
- **M3 · Eventos y Snackbars.** `MainActivity.kt`: consume `DownloadStarted/HistoryRemoved`, Deshacer con `SnackbarResult.Dismissed` y elimina la comparación de string de `:752`.
- **M4 · Metadatos.** `MainActivity.kt`: `openSearchResult` pasa `MediaMetadata`, y `enrichLibraryMetadata` hace write-back con `attachMedia` y concurrencia 4.
- **M5 · Re-tap.** `MainActivity.kt` `openSearchResult`: excluye entradas con `isDeleting` (`:1655`).

**Ola 5 · Integración final (secuencial)**
- **M6 · Conexión de la Biblioteca.** `MainActivity.kt`:
  - `UiState.savedTitles`;
  - derivaciones de L2 con `hideAdult` (quita `:1235-1243`);
  - navegación raíz ↔ Ver todo ↔ detalle;
  - callbacks de U1, U2, U4, U6, U10, U12 hacia las acciones de S4;
  - banner de migración.
- **G5 · Puerta completa.** `./gradlew testDebugUnitTest`, más `./gradlew installDebug` en el emulador.

**Ola 6 · Verificación (revisores en paralelo, solo lectura; los hallazgos vuelven al dueño)**
- **V1 · Invariantes de Cast y lifecycle.** Diff contra AGENTS.md §3, sobre todo §3.5. Agente `ecc:kotlin-reviewer`.
- **V2 · Concurrencia y pérdida de datos.** Revisa carreras de descarte, gracia, `deleteBatch`, migración y barrido. Agente `ecc:silent-failure-hunter`.
- **V3 · Accesibilidad.** Checklist de §3.6 sobre U1–U13.
- **V4 · Layout y tokens.** §6 con trinquete en verde, sin literales fuera de escala en `ui/library/` y `heightIn` en lugar de alturas fijas.
- **V5 · Glosario.** Grep de violaciones: "Eliminar", "Guardar" con sentido de descargar, "Ver ahora", "Direct Play", textos en inglés y strings sin `strings.xml` en los archivos tocados.
- **V6 · QA en emulador.** Pruebas manuales de §5 (8 casos) siguiendo `docs/AI_DEBUGGING.md`, con capturas a 100 % y 200 % de fuente, en vertical y en apaisado.
- **V7 · Documento.** Marca en este documento lo implementado, lo diferido y lo verificado. Cierra los "pendientes de verificar" de §4 y §6.

**Total: 56 agentes:**
- A0;
- 6 de contratos (C1–C5, M1);
- 6 de lógica (L1–L6);
- 11 de sesión y app (S1–S10, W1);
- 16 de UI (U1–U15, U17);
- 5 de conexión (M2–M6);
- 7 de verificación (V1–V7);
- 4 de puertas (G1, G2, G3, G5).

### 7.4 Grafo de dependencias
```
A0 ─► Ola1 {C1 C2 C3 C4 C5 M1} ─► G1 ─► Ola2 {L1..L6} ─► G2 ─┬─► Carril S: S1→S2→…→S10→W1 ──┐
                                                               └─► Carril U-a {U3 U5 U7 U8 U9   │
                                                                   U10 U12 U13 U14 U15 U17} ───┴─► G3
G3 ─┬─► Carril U-b {U1 U2 U4 U6 U11} ──────────┐
    └─► Carril M: M2→M3→M4→M5 ─────────────────┴─► Ola5: M6 ─► G5 ─► Ola6 {V1..V7}
```
Rutas críticas: la cadena S (10 eslabones sobre `LibrarySession.kt`) y M6. Las olas de UI corren en paralelo con ellas.

### 7.5 Ficha que recibe cada agente
```
Rol: <ID> · <responsabilidad única>
Lee primero: AGENTS.md, docs/LIBRARY_REDESIGN.md §<secciones>
Archivos que PUEDES escribir: <lista exacta>
Archivos solo lectura relevantes: <lista>
Contratos que consumes (no los modifiques): <tipos/firmas de C1–C5, L1–L5>
Aceptación: <criterio observable + tests que deben existir/pasar>
Gradle: <"tienes la ficha: compileDebugKotlin + tests de tu área" | "NO ejecutes gradle">
Prohibido: commits, tocar otros archivos, cambiar contratos, borrar comentarios ajenos,
           romper AGENTS.md §3/§6.
Entrega: recibo con archivos tocados, funciones o composables cambiados, tests añadidos,
         decisiones tomadas, riesgos y pendientes. Si necesitas un cambio de contrato, pídelo
         en el recibo y no lo hagas.
```

### 7.6 Protocolo de coordinación
- **Orquestador** (sesión principal):
  - lanza las olas y asigna la ficha de Gradle;
  - reenvía los fallos de cada puerta al dueño por `SendMessage`;
  - resuelve las peticiones de cambio de contrato reasignándolas al dueño original;
  - hace un commit por ola con mensaje convencional y `Co-Authored-By`, solo con aprobación del usuario.
- **Conflictos de diseño entre agentes:** decide el orquestador con este documento como fuente de verdad, y el arbitraje queda anotado en la sección correspondiente.
- **Reintentos:** si un agente falla dos veces la misma puerta, se escala al usuario con el diagnóstico. No se insiste a ciegas.
- **Aislamiento:** espacio de trabajo compartido con archivos disjuntos por ola, sin worktrees. Las cadenas secuenciales evitan los merges de `LibrarySession.kt` y `MainActivity.kt`.
