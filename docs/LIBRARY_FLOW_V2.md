# Biblioteca v2 — flujo desde los casos de uso reales

Estado: **propuesta consolidada, sin implementar**. Extiende y corrige `docs/LIBRARY_REDESIGN.md` (v1); donde chocan, manda este documento.
Origen: debate de 8 especialistas (producto, flujos, capacidad, léxico, arquitectura Android, accesibilidad, interacción, seguridad) en dos rondas; los informes completos y las réplicas están en el scratchpad de la sesión (`lib-v2/01…09`). Cada regla de abajo sobrevivió a la réplica cruzada o se decidió expresamente.

## 1. Diagnóstico

La v1 ordenó la interfaz pero conserva un modelo de un solo nivel: todo lo que está en `library` es «una descarga de la app». De ahí salen los fallos frente al uso real:

1. Marcar y descargar no se distinguen: todo `download` entra en Mi lista e Historial (`LibrarySession.kt:1403, 1508, 1674, 1692`), y `saveTitle` fija `lastPlayedAt` en muestras sin calificar (`:1716-1726`), con lo que marcar un título lo mete en Historial.
2. No existe «tengo elegida esta versión, aún no la bajo»: `SavedTitle` no guarda release y cerrar el selector cancela la preparación.
3. Un video en la carpeta que la app no descargó es invisible e imposible de reproducir o transmitir (`PlaybackProvider.target()` exige un `DownloadEntry`).
4. Insignias falsas («En Descargas», «En tu biblioteca») calculadas sobre `library` cruda.
5. Borrados sin guarda (verificado): `deleteErase`, `confirmClearAll`, `requestDelete`, `deleteBatch` no consultan lease ni sesión Cast (guardas existentes solo en `:475, 551, 570, 1819, 1847, 1858, 1952`); `confirmClearAll` deja fantasmas con error.

## 2. Hechos verificados que condicionan el diseño

- El motor preasigna: `f.set_len(f_len)` (`engine-rs/crates/wt-storage/src/storage/layout.rs:68,87`). Una descarga a medias ya tiene tamaño y nombre finales en la carpeta del usuario. **Tamaño o nombre nunca prueban completitud.**
- Sin permisos de almacenamiento en el manifest: solo es enumerable una carpeta SAF elegida por el usuario. El grant persistido es de lectura **y escritura** (`DownloadStorage.kt:208-214`): el copy no puede decir «solo lectura».
- Todo lo que vive en `library` se trata como propio de la app y se borra (`deleteBatch` `:1998-2001`, `confirmClearAll` `:2575`, barrido de arranque `:189-190`).

## 3. Los tres niveles de compromiso

| Nivel | Qué dice el usuario | Qué crea | Qué NO hace |
|---|---|---|---|
| **Mi lista** | «Quiero tenerlo a la vista» | `SavedTitle` | No descarga, no crea entrada, no toca Historial |
| **Fijar versión** | «Si lo veo, que sea esta versión» | `PinnedSource` (release exacta) + implica Mi lista | No descarga, no crea `DownloadEntry` |
| **Descargar** | «Quiero el archivo» | `DownloadEntry` + implica Mi lista + versión fijada | Nunca crea Historial; Historial = ≥60 s vistos |

Cuarto estado, que no es un compromiso sino un hecho: **En este teléfono** = archivo completo presente (descargado con CiniTo o encontrado en la carpeta).

Reglas de implicación: cada nivel implica los anteriores y lo dice en el Snackbar («Agregado a Mi lista con esta versión · Deshacer»); Deshacer revierte todo de forma atómica. Marcar con ＋ durante una muestra guarda la marca y fija la versión en uso; la muestra se descarta igual al salir antes de 60 s.

## 4. Modelo de dominio

- `SavedTitle` (existente): solo título. No cambia salvo que `upsert` y `rekey` deben cuidar su relación con los pins.
- `PinnedSource` en **almacén propio** `PinnedSourceStore`: clave (titleKey, season?, episode?); guarda infohash, magnet, nombre, tamaño, `badges` estructurados (calidad/idioma, para preferencia futura), `fileIndices?`, providerId, `pinnedAt`. Una por alcance; fijar otra reemplaza y ofrece Deshacer. Pins efectivos = pins ∩ títulos marcados. Quitar el título quita sus pins y Deshacer restaura ambos. `rekey` copia→cambia→borra.
- **Locales: almacén propio, nunca dentro de `library`.** `LocalVideo` (índice derivado del escaneo, no persistido) + `LocalVideoState` (hechos del usuario: posición, visto, oculto, metadatos; persistido) + `LocalLibrary` (reconciliación: `Adopt | Relink | MarkStale | Skip`). Un adaptador sintético a `DownloadEntry` existe solo en el borde de reproducción. Con esto `deleteBatch`, `confirmClearAll` y el barrido de arranque son no-ops sobre locales por construcción.
- Clave local `lf:` + sha1(authority|docId|size)[0..16]; prefijo no hexadecimal para escapar de barridos que asumen hex. Relink por (tamaño exacto, nombre) solo con candidato único; si es ambiguo, `stale`, nunca relink. Se conserva el estado 30 días si el archivo desaparece.
- `ItemState` único y puro (bytes + visionado + intención + disponibilidad): genera icono, `stateDescription`, etiquetas y acciones de menú para tarjeta, lista, detalle, HUD y Cast. Entrada `ItemRef(Torrent | Local)`. Los textos de estado salen solo de aquí (corrige `DownloadStorage.kt:107-121`, estados en inglés hacia TalkBack).

## 5. Reconocimiento de la carpeta

- Ámbito MVP: una raíz SAF (la carpeta de descargas). El escáner acepta N raíces; la UI muestra una. Carpetas extra y «Elegir archivos» (grant por archivo, sin reescaneo) = fase 2. Sin carpeta SAF: CTA «Elegir carpeta» con pantalla explicativa antes del selector. NO VERIFICADO: que Android 11+ permita elegir la raíz de Download.
- Listado con `buildChildDocumentsUriUsingTree`, una consulta por carpeta; tope profundidad ≤6, ≤20 000 nodos, ≤60 s; un resultado `Partial` nunca poda. Trabajo fuera del mutex de `launchCommand`, job conflado, cancelación estructurada (nunca tragar `CancellationException`). Solo authorities con fd buscable (externalstorage, downloads, media).
- Disparadores: arranque (+2 s), Biblioteca visible con último escaneo >5 min, cambio de carpeta, manual en ⋮ (sin pull-to-refresh).
- **Completitud de un huérfano**, en este orden: extensión de video; sin sufijo parcial (`.part .crdownload .!ut .aria2 .tmp`); tamaño >0; ≥120 s sin cambios; no reclamado por ninguna entry (`files[].uri`, `downloadGroupUri`, MediaStore `_ID`); 3 muestras de 4 KiB (33 %, 66 %, final) sin ser todo ceros. Más: **las carpetas propias de la app (`<título>-<uuid>`) sin entry nunca se adoptan solas**; se ofrecen en lote con «Reconocer». `st_blocks` bajo 90 % solo como señal negativa (NO VERIFICADO en FAT/exFAT/FUSE).
- Límite honesto: 3 muestras solo cazan parciales groseros (un archivo 95 % completo pasa ~86 % de las veces). Falso negativo admitido: parcial ajeno preasignado sin sufijo. Falso positivo admitido: bloque de ceros legítimo → «Reconocer».
- Lo dudoso (`Skip(reason)`, jamás persistido) no entra en tarjetas, pero **siempre hay una línea visible y descartable** en «En este teléfono»: «N videos aún no están completos · Reconocer». Texto «Sin confirmar», no «Incompleto».
- Auto-adopción de lo que pasa la prueba, con aviso: chip «+3 nuevos»; Snackbar solo si el usuario inició el escaneo. Sin confirmar por lote.
- Reproducción: `content://<app>.playback/lf:<grupo>/<i>/<nombre>` con 3 costuras de una línea (`PlaybackProvider.target ?: localLibrary.entry(key)`, sumidero en `recordPlaybackPosition`, `library + local.entries` en `findMatchingEntry`). Ojo: hay ≥9 sitios que hoy hacen `library.find{it.key==…}` (p. ej. `markWatched :1780`, `attachMedia :1753`); bajan a 3 solo si el constructor de acciones enruta por `isLocalKey`.
- Transmitir a TV: `CastMediaServer.serveContentUri` ya sirve `content://` con rangos; un local se transmite igual que una descarga. Paridad total: Seguir viendo, siguiente episodio, visto y Cast.
- Identificación de metadatos de locales: **parser local por defecto**; consultar TMDB/JustWatch con nombres de archivo privados exige opt-in propio, apagado por defecto (hoy `enrichLibraryMetadata` envía todo `library` con el ajuste activo por defecto).

## 6. Interfaz y vocabulario

- Glosario (corrige §3.5 de v1): **Mi lista** (marca), **Fijar versión / Versión fijada / Buscar versión** (verbo «Fijar», sustantivo «versión»; «fuente» solo en código y glosario técnico; «Guardar» sigue prohibido), **Descargar**, **En este teléfono**, **Descargas** = solo transferencias activas, en pausa o con error, **Descargado**, **Visto**, **Transmitir a TV**, **Quitar** (no toca archivos), **Borrar** (archivo, con diálogo fuerte). Semillas = `reportedSeeders`. Prohibidos: «Archivo local», «Encontrado», «Enviar a TV», «Direct Play», «En tu biblioteca» como estado, «Sin conexión» como fila.
- Tres verbos, tres glifos, tres canales: Mi lista = Bookmark, Fijar = PushPin, Descargar = Download → DownloadDone; ✓ solo para visto. Bookmark y Pin son **toggles separados**. Un indicador por canal (disco ← bytes, barra/✓ ← visionado, subtítulo ← intención + origen).
- Un solo estante para lo descargado: una entidad, un estante. «Descargas» = transferencias no completas; al verificarse pasa a «En este teléfono», que aparece siempre que haya ≥1 ítem. Mezcla ambos orígenes con el mismo póster ⬇✓; el origen va en subtítulo con icono + texto («Descargado en CiniTo» vs Folder «De tu carpeta») y el menú se decide por **origen**, no por `directPlay` (`GalleryLibraryScreen.kt:230`).
- Fila de release: Reproducir · Descargar · Fijar (48 dp) · ⋮. El botón de título nombra destino y costo: «Reproducir» (teléfono) · «Reproducir · 1080p, por internet» (fijada) · «Buscar versión». Precedencia: en el teléfono > fuente fijada > última fuente > buscar; entre copias gana progreso > pin > más reciente, y sin criterio, selector. Tocar una tarjeta nunca lanza a la TV; con Cast activo el botón dice «Reproducir en TV».
- Menú de un local: Reproducir · Transmitir a TV · Buscar datos · Mi lista ─ Quitar de la biblioteca. Nunca «Descargar» ni controles de motor.
- Copy de permiso (corregido): «Aquí guarda CiniTo tus descargas y reconoce tus videos. No mueve ni borra tus otros archivos.» Verdadero solo mientras no exista «Borrar archivo».
- Pin muerto: «Esta versión ya no responde · Buscar otra», con foco.

## 7. Borrado y seguridad

- **MVP: solo «Quitar»** (oculta, reversible) para archivos que la app no descargó. Condición del MVP: Detalles con carpeta y tamaño; Snackbar «El archivo sigue en tu teléfono · Deshacer»; Ajustes › «Videos quitados (N) · Restaurar». Sin esa vía, Quitar es irreversible. «Quitar» no se bloquea durante Cast (solo oculta).
- «Borrar archivo» = fase 2: solo en Detalle, sin acción personalizada de accesibilidad, fuera del borrado masivo, diálogo con nombre, tamaño y carpeta, aviso de que la app no lo descargó.
- Todo borrado masivo o automático exige allowlist por `downloadGroupUri` y origen torrent. La guarda de lease/Cast vive en la sesión, no en la UI; avisa «N en uso no se borraron» y no deshabilita botones (anuncia la causa por `liveRegion`). Escáner de solo lectura **por construcción** (con test de código fuente). Fantasma ERROR → «Sin archivos» si hay progreso, se quita si no.
- Seguridad adicional (08): el token del Cast aparece en logcat (`CastMediaServer.kt:152, 448`; `DlnaCastClient.kt:326`); subtítulos sin tope (`readBytes`, `:1054`); `file://` se acepta como fuente; `repairFileUri` abre en `rw`. Todo local se sirve con el token de un solo documento ya existente.
- Backup: `saved_titles` y `pinned_sources` entran en las reglas de backup (ambos XML + `full-backup-content`) **con infohash y magnet** (decisión del usuario: el pin se restaura tras reinstalar). Costo asumido: los magnets viajan al backup en la nube de Android; el informe de seguridad (R-SEC-14/15) lo desaconsejaba. Mitigación: `PRIVACY.md` lo declara en el mismo PR y un interruptor en Ajustes permite excluir los pins del backup. Los locales no se respaldan. `ignored`/ocultos tampoco. Actualizar `PRIVACY.md` en el mismo PR.

## 8. Accesibilidad (reglas que se suman a las de v1)

Un estado = icono + `stateDescription` en español, nunca solo color; «No disponible» jamás `enabled=false` y atenúa solo el póster, texto a contraste pleno (secundario a 0,58 de opacidad da 3,37:1); botones de release ≥48 dp (hoy 40 dp, `TorrentReleaseCard.kt:417,444`); contraste TextPrimary sobre Primary 4,29:1 por corregir; `DeleteDialog` debe nombrar el título (`:13-14`); el contador «Buscando… N» no es `liveRegion` y el aviso de resultado se anuncia una sola vez; Deshacer ≥10 s (≥30 s con exploración táctil); el reproductor necesita `SnackbarHost` para avisar los efectos implícitos; test JVM exhaustivo sobre el producto de estados de `ItemState`.

## 9. Fases

**Fase 0 — hotfix independiente (cualquier orden respecto al resto):** guardas de lease/Cast en los cuatro borrados; fantasmas de `confirmClearAll`; `saveTitle` deja de fijar `lastPlayedAt`; descargas dejan de crear Historial con 0 s; insignias desde su fuente de verdad (Bookmark ← `savedTitles`, ⬇ ← descarga verificada) en `ExploreModels.kt:455-486`, `DiscoverScreen.kt:135,496`, `TorrentReleaseCard.kt:243-270`; «ya está en tu biblioteca» sobre una muestra oculta la promueve (`LibrarySession.kt:1381, 1436`); comparar por `media.id` y no por título+año.
**Fase 1 — MVP:** `ItemState`; Fijar versión + `PinnedSourceStore`; `LocalLibrary` + escaneo de una raíz + reproducción y Cast de locales; estante «En este teléfono»; Quitar + Restaurar; vocabulario y a11y de §6 y §8; backup (§7).
**Fase 2:** Borrar archivo; carpetas extra y «Elegir archivos»; metadatos de locales por red (opt-in); fijar por preferencia de calidad/idioma; resolución de duplicados avanzada.

## 10. Decisiones (confirmadas por el usuario con los valores por defecto; la 5 resuelta después por el usuario: **con magnet**)

1. Fijar versión guarda **la release exacta**, con caída a «similar en calidad e idioma» si muere (por defecto: sí). ¿O prefieres que fije solo una preferencia?
2. «Descargado» y «Encontrado en tu carpeta» conviven en **un solo estante** «En este teléfono» (por defecto: sí).
3. En el MVP no se borran archivos ajenos; solo se ocultan (por defecto: sí).
4. Una sola carpeta raíz en el MVP (por defecto: sí).
5. Respaldar Mi lista y los pins: ¿con magnet/infohash (restaura el pin tras reinstalar) o solo título y calidad (sin rastro en la nube)? (decidido: con magnet; el pin se restaura al reinstalar).
6. «Versión» sustituye a «fuente» en la UI (por defecto: sí; validar con tu oído, que es lo que cuenta).

## 11. Qué falta

No se ejecutó la verificación independiente de dos revisores (`santa-method`) ni criterios de aceptación formales; tampoco se compiló ni probó nada: este documento es análisis, no código. Puntos NO VERIFICADOS marcados en el texto: `st_blocks` en FAT/exFAT/FUSE, selección de la raíz de Download en Android 11+, comportamiento de DocumentsUI con un intent sin WRITE.
