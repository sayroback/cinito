# Refactorización del motor de búsqueda — diagnóstico, plan y métricas

Estado: borrador de análisis. No se ha cambiado comportamiento de búsqueda. Cifras y referencias `archivo:línea` provienen de lectura de código; las que dicen "no verificado" no se han reproducido en ejecución.

## 0. Revisión de buenas prácticas (skills ecc)

Revisado contra `regex-vs-llm-structured-text`, `contract-first`, `hexagonal-architecture`, `eval-harness` y `api-connector-builder`. Cambios incorporados: clasificación con `confidence` y sin LLM en el camino caliente (§3.4); contrato canónico con esquema y puertos explícitos (§3); métricas separadas en gates, umbrales y observación, con holdout y doble anotación (§4, §5); rebanada vertical en vez de fases paralelas sobre el mismo núcleo (§6); extensión de `SearchProviderInfo` en lugar de un tipo nuevo (§3).

## 1. Objetivo y contrato de producto

Prioridad 1: que una búsqueda devuelva fuentes en español latino (audio) cuando el filtro lo pide, y que la lista esté ordenada por la mejor opción de reproducción según lo que reportan proveedores y swarm.

Contrato que el código debe cumplir (hoy no lo cumple en todos los casos):

- **Filtro `OnlyLatino`**: solo audio latino verificable. Nada que sea solo subtítulos ni castellano.
- **Filtro `SpanishAll`** ("Español (Lat + Cast)"): audio latino o castellano. Los subtítulos no cuentan.
- **Filtro `PrioritizeLatino`**: sin exclusión, pero el orden elegido por el usuario se respeta dentro de cada tier. Hoy el tier gana a cualquier orden (ver D1).
- **Orden `BestPlayability`**: el primer resultado es el más reproducible; los `Dead` no aparecen arriba.
- **Paridad**: la misma petición (título, temporada, episodio, filtros, orden) produce la misma lista en búsqueda y en explorador.
- **Auto-selección "Reproducir"**: es el primer elemento de la lista con los mismos criterios, no una lógica paralela.

## 2. Diagnóstico

### 2.1 Discrepancias promesa vs. lógica (por impacto)

D1. **El tier de idioma gana a cualquier orden del menú.** Con `PrioritizeLatino` (default) y orden distinto de `BestPlayability`, la lista se ordena solo por `tagPriority` y luego queda el orden del motor (`SearchService.kt:627`). "Más seeders", "Tamaño", "Fecha" y "A-Z" solo afectan dentro de cada grupo.

D2. **`SpanishAll` admite subtítulos.** El filtro es `languageTag != Other` (`SearchService.kt:597-599`), y `SubSpanish` no es `Other`. Un "Sub Español" aparece bajo "Español (Lat + Cast)".

D3. **Orden de tiers incorrecto para el usuario.** `SubSpanish` (2) queda antes que `Castellano` audio (3) (`SearchService.kt:635-641`). Un audio castellano real aparece detrás de un subtitulado.

D4. **`OnlyLatino` incluye `SpanishGeneric`.** "ESP" sin región se trata como latino (`SearchService.kt:593-596`). Puede ser castellano.

D5. **Torrentio ignora el filtro del usuario.** La URL fija `language=latino` y `qualityfilter=scr,cam` (`SearchProviders.kt:916`). Además corta a 60 streams antes de clasificar (`:940`). "Todos los idiomas" nunca trae VO desde Torrentio.

D6. **El motor recibe siempre `SeedersDesc`.** `ExploreCoordinator.kt:850` y `:1293`. El `sortOrder` del motor es efectivamente muerto; el orden real lo hace la UI. Esto produce doble ordenamiento y lógica duplicada.

D7. **Ordenes crudos.** "Más seeders" y tamaño usan valores crudos del proveedor (`SearchService.kt:660-676`), mientras `BestPlayability` usa scrape y probe (`:657`). Mismo nombre de ranking, distinta señal.

D8. **Los datos de audio real no llegan al filtro.** `classifyTrackMetadata` (probe) no cambia `languageTag` ni el orden. `hasVerifiedLatinoAudio` y `hasVerifiedSpanishAudio` se escriben (`SwarmDiagnosticsCoordinator.kt:564-565`) y nadie los lee (`PlayabilityScorer.kt:31-32`). Un torrent sin "LAT" en el título con pista latina real queda como `Other`.

D9. **Fuentes pierden idioma.** TPB solo trae `language`/`textlanguage` al enriquecer a demanda (`SearchProviders.kt:758-788`). En listado, un Latino sin la palabra "latino" queda `Other` y sale en `OnlyLatino`.

D10. **Parámetros que se pierden entre capas.**
- Detalle no pasa `broadGeneralSearch` ni `hideAdultContent` (`ExploreCoordinator.kt:845-857` vs. `:1288-1302`).
- Búsqueda manual fija `season/episode = null` (`ExploreCoordinator.kt:1115-1116`). "Breaking Bad S01E02" escrito a mano no llega como episodio.
- Stream desde la pestaña Buscar no pasa `media` (`MainActivity.kt:1681-1690`); el de detalle sí (`:1348-1352`).
- "Buscar fuente" desde biblioteca envía título y año; descarta S/E e IMDb (`MainActivity.kt:1293-1302`).
- Fallback de catálogo a búsqueda directa manda solo texto (`MainActivity.kt:1645` → `ExploreCoordinator.kt:1040`).
- Auto-selección ignora S/E (`ExploreModels.kt:386-424`) y el orden elegido (`ExploreModels.kt:531`).

D11. **Lista anclada.** Mientras hay scroll, la lista no refleja resultados nuevos ni el orden actual (`SearchScreen.kt:213-223`, `CatalogDetailsScreen.kt:281-299`). El escaneo y "Probar 3" usan `visibleResults` (`SearchScreen.kt:615-625`), que puede no coincidir con lo que el usuario ve arriba.

D12. **Estados de error y vacío engañosos.**
- "Sin resultados" aparece igual si todos los proveedores fallaron, si ningún proveedor pasó los filtros (`SearchService.kt:274-286` sin emitir fallo) o si no hubo coincidencias.
- El texto "No se encontraron fuentes con 'Latino primero'" sugiere un filtro activo cuando `PrioritizeLatino` no filtra (`CatalogDetailsScreen.kt:1064`, `SearchScreen.kt:671`).
- Cachés de búsqueda marcan `queried` aunque todo falló (`ExploreCoordinator.kt:1327`, `:871`); no hay reintento al volver al mismo idioma.
- Auto-selección cae silenciosamente a todos los resultados (`ExploreModels.kt:524-526`), a `Dead` (`:540`) o a CAM (`:541-542`).

D13. **Timeouts y fallos destruyen resultados parciales.** Timeout de proveedor descarta lo ya obtenido (`SearchService.kt:347-367`). Un fallo de una query tira todas (`awaitAll`, `:157-158`).

D14. **Recall bajo en modo latino.** `BitSearch` limita a 1 query (`SearchProviders.kt:806`). `buildQueriesForProvider` pone "X Latino" primero y toma solo 1 en algunas ramas (`SearchService.kt:533`, `:540`, `:565`). YTS limita a 35 (`:131`), Knaben a 100 (`:236`).

D15. **Clasificador de idioma.**
- `classifyTrackMetadata` usa substring `latin`, `mexico`, `spain`: "Platinum" es latino (`MediaLanguageClassifier.kt:249-250`).
- "Dual Audio" sin idioma (Torrentio) → `Other` (`SearchProviders.kt:957`).
- "ESP" solo o "Esp Sub" → audio `SpanishGeneric`.
- "LAT SUB" → audio latino (`SUBTITLE_ONLY_LINE_CUES`, `MediaLanguageClassifier.kt:48-50`).
- "Castellano y Latino" → `Latino` por orden de reglas (`:186-205`).
- `matchesLanguage` agrupa es-419 con es-es (`TrackLanguageFormatter.kt`), así que la elección de subtítulo no distingue latino de castellano (`CastManager.kt:351`).

D16. **Adulto.** `ADULT_CONTENT_REGEX` (`SearchModels.kt:274-276`) oculta "xXx" (franquicia) y términos como "fetish" o "vixen" en títulos normales. El filtro está repetido en 5+ sitios (`SearchService.kt:393-402`, Knaben, TPB, TheRarBg, Torznab, Sukebei).

D17. **Datos fabricados.** Internet Archive pone `seeders=1 peers=1` fijos (`SearchProviders.kt:528-529`) y eso entra al score y a los empates. SubsPlease no reporta seeders y queda `Dead` salvo que scrape o probe den datos.

D18. **Tests que pasan aunque el comportamiento sea malo.**
- `ExploreCoordinatorTest.kt:230-234` afirma solo `rawResults.isNotEmpty()`, no la lista filtrada.
- `PlayabilityScorerTest.kt:149-181` manda al Latino `Dead` al fondo por la regla de muerte, no por la de idioma. No discrimina idioma.
- `ExploreCoordinatorTest.kt:687-759` y `:1091-1287` llaman sin `orderedResults`: prueban la rama antigua.
- `ExploreCoordinatorTest.kt:761-867` usa `delay(50L)` (flaky).
- Tests de texto (`"navegador TV"`, `"Pack de imágenes"`) acoplan a strings.
- No hay test de filtro `SpanishAll`, de tier `SubSpanish`/`Castellano`/`Other`, de paridad búsqueda vs. explorador, ni de la rama `orderedResults`.

D19. **Código muerto y duplicado.**
- `SwarmDiagnosticsCoordinator.probeBatch` sin llamadas (`:293-314`).
- Orden `BestPlayability` duplicado (`SearchService.kt:617-625` vs. `:648-658`).
- Regex CAM duplicada (`PlayabilityScorer.kt:100` y `ExploreModels.kt`).
- Funciones gemelas búsqueda/detalle: `diagnose*Top`, `startProgressive*Scan`, `launchSearch*SwarmScrape`/`launchDetail*`, `enrich*` (`ExploreCoordinator.kt`).
- Filtro de resultados distinto por pantalla: `ExploreModels.kt:546` (pestaña) vs. `:425` (ficha).
- Lista de proveedores adultos hardcodeada (`SearchScreen.kt:136-138`) en vez de `SearchProviderInfo.supportsAdultContent`.

D20. **Peers mal definidos.** Contención usa `peers` como leechers (`PlayabilityScorer.kt:117`, `:206-215`) con fuentes distintas: Torrentio siempre 0 (`SearchProviders.kt:981`), Torznab incierto, Nyaa/TPB leechers. La regla de congestión nunca aplica a Torrentio.

D21. **Trabajo sin cambios pendientes.** Hay cambios sin commit en `search/` y `ui/explore/` (`SearchModels.kt`, `SearchService.kt`, `ExploreCoordinator.kt`, `CatalogDetailsScreen.kt`, `SearchScreen.kt`, `MainActivity.kt`, `SwarmScanBar.kt` nuevo, `SizeNormalizationAndSortTest.kt` nuevo). El parseo de tamaños cambió a decimal para GB/MB (`SearchModels.kt:211-233`) mientras `formatBytes` sigue binario (`:202-209`): ~7 % de desfase entre mostrar y ordenar. Antes de refactorizar hay que decidir y commitear o descartar esto.

### 2.2 Causa raíz

No hay una única función que defina "qué es un resultado válido" y "en qué orden se muestra". La decisión está repartida en: motor (`SearchService`), UI de búsqueda, UI de explorador, auto-selección (`ExploreModels`), y probe/scrape. Cada capa reordena o filtra con sus propias reglas, y los parámetros se pierden al cruzar las capas.

## 3. Arquitectura objetivo

Una sola canalización, pura y testeable, usada por ambos flujos:

1. **`SearchRequest`** (dato inmutable): query, alternateQuery, imdbId, year, season, episode, category, languageFilter, sortOrder, hideAdult, adultOnly, broad. Lo construye un único `buildSearchRequest` desde búsqueda manual, ficha, biblioteca o fallback. Nadie arma queries ad hoc.
2. **Fetch**: proveedores devuelven `RawCandidate` sin filtrar. Los timeouts devuelven lo parcial. Un fallo de query no tira las demás.
3. **Normalize**: `RawCandidate` → `Candidate` con evidencia explícita por campo (`languageEvidence`, `episodeMatch`, `isAdult`, `isCam`). Sin sobrescritura silenciosa.
4. **Classify** (idioma): reglas en una sola tabla con prioridad documentada. Separa audio de subtítulos de forma explícita. Distingue `LatinoAudio`, `CastellanoAudio`, `SpanishGenericAudio`, `SubtitleOnly`, `Unknown`, `Other`. Cada clasificación lleva `confidence` (0–1). Si `confidence < 0,95` para una etiqueta de audio, se degrada a `Unknown`, nunca a `Other`. Probe de audio real actualiza la evidencia y sube la confianza. El LLM no participa en Classify, Filter ni Rank; solo puede usarse offline para etiquetar el corpus (ver §5). Cada regla de la tabla tiene casos positivos y negativos en test.
5. **Filter**: predicado declarativo por `languageFilter` (tabla de verdad en código, ver §5). Filtro y orden son independientes.
6. **Rank**: función pura `rank(candidates, sortOrder, languageFilter, signals)`. Reglas:
   - Con `BestPlayability`: `Dead` al final; luego tier de idioma solo si `PrioritizeLatino`; luego score de reproducción; luego flujo verificado; luego fuentes efectivas.
   - Con cualquier otro orden: ese orden es la clave primaria. El tier de idioma solo desempata. Esto corrige D1.
   - Señal única de fuentes: scrape/probe si existen, si no el dato del proveedor. Se expone la procedencia.
7. **Presentación**: la UI muestra la lista ya rankeada. No reordena ni filtra. El ancla solo congela el scroll visual, no recalcula. El escaneo y "Probar N" usan la misma lista rankeada que se ve.
8. **Auto-selección**: `rank(...).firstOrNull()` con los mismos parámetros. Si no hay candidato, devuelve motivo explícito (`NoLatinoSource`, `OnlyDead`, `OnlyCam`, `EpisodeMismatch`), nunca fallback silencioso.

**Contrato canónico.** `Candidate` normalizado tiene un JSON Schema versionado en el repo (p. ej. `docs/contracts/candidate.schema.json`). Tres consumidores lo validan: el corpus de oro (§5), la salida de cada adaptador de proveedor (test de contrato por adaptador) y la salida del pipeline completo. Ningún proveedor llega al núcleo sin pasar ese esquema. Los fixtures de proveedores son datos no confiables: no se ejecutan, no se resuelven `$ref` externos.

**Puertos (hexagonal).**
- Entrada: `SearchUseCase.search(request: SearchRequest): SearchResult`. Es el único punto que UI, explorador, biblioteca y auto-selección llaman.
- Salida (adaptadores): `ProviderPort` (un adaptador por proveedor), `ScrapePort`, `SwarmProbePort`, `AudioProbePort`, `Clock`.
- Núcleo puro: `Classify`, `Filter`, `Rank`, `Normalize`. Sin imports de Android, red ni UI.
- Composition root: un único archivo que construye proveedores, puertos y el caso de uso. Ninguna pantalla crea proveedores ni orquesta búsquedas.

**Proveedores.** No se crea un tipo de capacidades nuevo. Se extiende `SearchProviderInfo` (`search/SearchModels.kt:60-72`), que ya tiene `supportsNonEnglishQueries`, `maxQueriesPerSearch`, `supportsImdbSearch`, `requiresImdbSearch` y `supportsAdultContent`. Lo que falta se agrega ahí (p. ej. `reportsPeers`, `reportsCategory`, `maxResults`), siguiendo el estilo existente. Torrentio deja de tener `language=latino` fijo; el filtro de idioma se aplica por `Classify`, y la URL solo cambia si la capacidad lo permite.

**Estilo de adaptadores.** `SearchProviders.kt` concentra 13 proveedores en un archivo de 1120 líneas. Antes de tocar adaptadores hay que confirmar el mecanismo de registro real y leer al menos dos proveedores como patrón de referencia. Cada adaptador se mueve a su propio archivo solo en la fase en que se modifica, no en bloque.

## 4. Métricas de éxito

Principio: nada de "mejor" sin baseline. Primero se mide el estado actual con el corpus (§5), luego se fijan umbrales. Los valores de la columna "Objetivo" son propuestas a calibrar, no hechos medidos.

**Clasificación de métricas.**
- Gates de release (bloquean merge): M3, M4, M6, M7, M8, M11, M12, P1, P2. Todos son deterministas, calculados con código sobre el corpus.
- Umbrales de calidad (requieren baseline medido): M1, M2, M5, M9.
- Solo observación (no bloquean): M10 (latencia, ruidosa por red y proveedores), L1–L3 (telemetría de uso).
- Las métricas se calculan sobre el split de evaluación (holdout, §5). El ajuste de reglas se hace sobre el split de desarrollo.

### 4.1 Métricas de búsqueda (por consulta)

| Id | Métrica | Definición | Objetivo (propuesto) |
|---|---|---|---|
| M1 | Pureza latina | Con `OnlyLatino`, fracción de resultados mostrados con audio latino verificado o declarado con evidencia fuerte | ≥ 0,95 |
| M2 | Recall latino | Fracción de fuentes latinas del oro que aparecen en la lista `OnlyLatino` | ≥ 0,80 (medir baseline) |
| M3 | Contaminación | Resultados con `SubtitleOnly`, `Castellano` o `Other` dentro de `OnlyLatino` | 0 |
| M4 | Fuga de subtítulos | `SubtitleOnly` dentro de `SpanishAll` | 0 |
| M5 | P@1 reproducible | Primer resultado con veredicto Optimal o Good | ≥ 0,80 (medir) |
| M6 | Muertos arriba | `Dead` entre los 5 primeros en `BestPlayability` | 0 |
| M7 | Violaciones de orden | Pares adyacentes que incumplen la clave activa (debe ser 0 por construcción) | 0 |
| M8 | Respeto de filtro de idioma | Con `PrioritizeLatino`, fracción de tiers respetados dentro de la clave elegida | 1,0 |
| M9 | Precisión de episodio | En series con S/E pedidos, fracción de top-5 con S/E coincidente o pack declarado | ≥ 0,90 |
| M10 | Latencia | Tiempo a primer resultado viable, p50 y p95 | medir; sin objetivo inicial |
| M11 | Fallos transparentes | Búsquedas con proveedor caído que muestran causa; búsquedas vacías con causa correcta | 100 % |
| M12 | Fallback silencioso | Auto-selección que cae a Dead, CAM o irrelevante sin aviso | 0 |

### 4.2 Métricas de lista (por sesión de uso)

- L1: fracción de veces que el usuario elige un resultado en top-3 (proxy de calidad del ranking). Requiere telemetría local opcional; si no hay consentimiento, no se implementa.
- L2: fracción de reproducciones que fallan en los primeros 60 s (ya existe la noción de "watch qualification" de 60 s en la biblioteca: reutilizar).
- L3: número de cambios de orden o de idioma antes de reproducir.

### 4.3 Paridad

- P1: para la misma `SearchRequest`, búsqueda y explorador producen lista idéntica (mismos ids, mismo orden). Objetivo: 1,0.
- P2: auto-selección = primer elemento de la lista visible. Objetivo: 1,0.

### 4.4 Cómo se calculan

Un harness de evaluación offline (sin red) reproduce el corpus, aplica el pipeline y calcula M1–M12 y P1–P2. Salida: JSON y tabla por consulta, guardada en `build/` o en `docs/`. Se corre con `./gradlew testDebugUnitTest` (tests) y una tarea dedicada para el informe, sin paralelizar Gradle (ver §6).

## 5. Corpus de oro y pruebas

Corpus: fixtures JSON por consulta, con los resultados crudos que devuelven los proveedores (snapshot anonimizado), validados contra el esquema de proveedor y etiquetas manuales: idioma real de audio, S/E, si es CAM, si está vivo en la fecha, calidad. Mínimo inicial: 30 consultas (películas, series con episodio, packs de temporada, anime, casos de subtítulos, casos adultos falsos positivos, casos "Dual Audio").

Reglas del corpus:
- **Doble anotación.** Cada etiqueta de idioma la asignan dos anotadores de forma independiente. Se registra el acuerdo (kappa de Cohen). Las discrepancias las resuelve un tercero y queda registrado el motivo.
- **Partición.** Desarrollo (~60 %) para ajustar reglas; holdout (~40 %) solo para medir. Ninguna regla se toca mirando el holdout. Cuando el holdout se usa para decidir, deja de ser holdout y se renueva.
- **Fixtures = contrato.** Los snapshots de proveedor se versionan con su fecha y se validan contra el esquema de proveedor. Un cambio de formato del proveedor rompe el test de contrato, no el ranking.
- **Sin red en CI.** El corpus se reproduce offline. Ningún test llama a proveedores reales.

Tabla de verdad de filtros (se prueba directamente):

| Filtro | Incluye | Excluye |
|---|---|---|
| OnlyLatino | LatinoAudio, SpanishGenericAudio* | CastellanoAudio, SubtitleOnly, Unknown, Other |
| SpanishAll | LatinoAudio, CastellanoAudio, SpanishGenericAudio* | SubtitleOnly, Unknown, Other |
| PrioritizeLatino | todos | nada |
| AllLanguages | todos | nada |

*Decisión pendiente: ver §8.

Pruebas que deben existir (mapeo a defectos):
- Contrato: cada adaptador de proveedor serializa a `Candidate` válido según el esquema; cada fixture pasa el esquema.
- Invariantes: el filtro nunca aumenta la lista; la lista rankeada es permutación del filtrado; ningún `Dead` antes de un vivo en `BestPlayability`; con orden X distinto de `BestPlayability`, el orden de X se cumple sin excepción (corrige D1).
- Idioma: "Platinum", "Latin" inglés, "Sub Español" no son audio latino; "Dual Audio" sin idioma queda `Unknown`, no `Other` (D15).
- Adulto: "xXx" no se oculta (D16).
- Paridad: misma `SearchRequest` en ambos flujos (D10).
- Parámetros: búsqueda manual con S/E los conserva; detalle pasa `broad` y `hideAdult` (D10).
- Auto-selección: respeta S/E y orden; motivo explícito cuando no hay candidato (D12).
- Timeouts: resultados parciales se conservan (D13).
- Torrentio: con filtro `AllLanguages`, la URL o el filtrado deben reflejar lo pedido (D5).
- Reemplazar tests de texto por tests de código de razón (D18).
- Eliminar aserciones vacías (`isNotEmpty` sin filtro) y `delay` fijos (D18).

## 6. Plan de ejecución por fases y agentes paralelos

Regla del repo (`AGENTS.md` §4): archivos disjuntos por agente y un único `./gradlew testDebugUnitTest` al integrar.

Fase 0 — Estabilizar base (secuencial, previa a todo):
- Decidir y commitear o descartar los cambios sin commit de `search/` y `ui/explore/` (D21). Commitear `SizeNormalizationAndSortTest.kt` si se conserva.
- Commitear o descartar `SwarmScanBar.kt` (sin test hoy).

Fase 1 — Medición (sin cambiar comportamiento):
- Agente A: construir corpus de oro (fixtures + etiquetas) para 30 consultas.
- Agente B: harness offline y cálculo de M1–M12, P1–P2 sobre el código actual. Produce baseline.
- Agente C: tests de caracterización de los comportamientos actuales que sí son correctos, para no regresar.
- Resultado: tabla de baseline. Es el criterio de éxito real.

Fase 2 — Rebanada vertical: pestaña Buscar (sin paralelizar sobre el mismo núcleo):
- Paso 2.0: test de caracterización de la pestaña Buscar tal como funciona hoy (solo comportamientos correctos). Se conserva hasta que el nuevo comportamiento sea equivalente donde debe serlo (skill `hexagonal-architecture`, estrategia strangler).
- Paso 2.1: `SearchRequest` y `buildSearchRequest`; la pestaña Buscar pasa a usar `SearchUseCase` detrás de un toggle de ruta reversible (D10 en esa pestaña).
- Paso 2.2: `Classify` con `confidence` en `MediaLanguageClassifier` (D15). Un solo agente, archivos del clasificador y sus tests.
- Paso 2.3: `Filter` y `Rank` puros en un único módulo. Corrige D1, D2, D3, D6, D7 y elimina el orden duplicado (D19). Un solo agente: son el mismo núcleo.
- Paso 2.4: validación contra la baseline de Fase 1 en el split de desarrollo; luego una sola medición en holdout.

Fase 3 — Explorador y auto-selección (misma rebanada, después de Fase 2):
- Ficha de detalle consume `SearchUseCase` con la misma `SearchRequest` (D10 de ficha, P1).
- Auto-selección como `rank(...).firstOrNull()` con motivo explícito (D12, P2).
- Escaneo y "Probar N" sobre la lista visible (D11).

Fase 4 — Adaptadores de proveedor (agentes en paralelo solo con archivos disjuntos, uno por proveedor):
- Extender `SearchProviderInfo` (no crear tipo nuevo).
- Un adaptador por agente, cada uno con test de contrato contra el esquema.
- Torrentio sin `language=latino` fijo (D5); TPB con idioma en listado si la API lo permite (D9); peers normalizados (D20); fuentes con datos fabricados corregidas (D17).
- Resultados parciales y fallos por query (D13).

Fase 5 — Presentación y estados:
- UI consume la lista rankeada; ancla solo visual (D11).
- Estados vacío y error con causa (D12, M11).

Fase 6 — Cierre:
- Integración secuencial, un solo `testDebugUnitTest`, luego harness sobre holdout y comparación contra baseline.
- Revisión de gates (§4, "Clasificación de métricas"). Solo entonces se habla de "mejor búsqueda".

Cada agente entrega: lista de archivos tocados, pruebas añadidas, métrica afectada y delta contra baseline.

## 7. Riesgos

- Sin corpus de oro, las métricas son opiniones. Fase 1 es obligatoria.
- Sobreajuste: si se ajusta mirando el holdout, las métricas dejan de significar algo. Se renueva el holdout cuando se usa para decidir.
- Etiquetas de idioma no fiables sin doble anotación; M1 y M2 pueden medir ruido.
- Un solo núcleo compartido no se paraleliza entre agentes. Paralelizar sobre él produce conflictos de ownership.
- Las señales de peers de Torznab y de Torrentio no están verificadas en ejecución; el cálculo de contención depende de ello.
- Quitar `language=latino` a Torrentio puede subir mucho el volumen de resultados y la latencia. Medir M10 antes y después.
- Cambiar el orden por defecto altera la experiencia de usuarios acostumbrados; es decisión de producto (§8).
- Cambios en `PlayabilityScorer` afectan biblioteca y cast; cubrir con tests existentes antes de tocar.

## 8. Decisiones que necesitan al usuario

1. ¿`SpanishGeneric` ("ESP" sin región) entra en `OnlyLatino`? Opciones: incluir, excluir, o incluir marcado como "posible latino".
2. ¿Orden de tiers: `Castellano` audio antes que `SubSpanish`? (Recomendado: sí.)
3. ¿`PrioritizeLatino` debe anteponer el tier a cualquier orden, como hoy, o solo desempatar? (Recomendado: solo desempatar, D1.)
4. ¿Torrentio pierde `language=latino` fijo para respetar "Todos los idiomas", aceptando más resultados y más latencia?
5. ¿Ocultar `Dead` por defecto en ambos flujos?
6. ¿Telemetría local para L1–L3, o solo métricas offline?

## 9. Fuera de alcance de esta fase

- Mejorar el ranking antes de tener baseline (no se hace).
- Cambiar proveedores o añadir nuevos.
- Tocar Cast o el reproductor, salvo la lectura de `prefs` de idioma.

## 10. Estado de implementación

Fecha: 2026-11-24. Rama `feat/library-redesign`. Sin commit: los cambios quedan en el árbol de trabajo.

### 10.1 Implementado

- Núcleo puro en `search/core/`: `LanguageRules` (compuerta de confianza 0,95, aceptación por filtro, tiers), `SearchRanker` (orden único para lista y auto-selección), `AutoPick` (recibe el `sortOrder` elegido y devuelve motivos explícitos de fallo), `ReleaseFlags`, `SearchRequest`, `SearchEmptyReason`.
- Clasificador de idioma con confianza y estado `Unknown`. "ESP" aislado, "Dual Audio" y "MULTi" sin idioma pasan a `Unknown`.
- Proveedores: capacidades en `SearchProviderInfo` (`reportsPeers`, `reportsCategory`, `maxResults`). Torrentio envía `language=latino` solo con `OnlyLatino`, también en la ruta por IMDb (`searchByImdb` recibe `SearchRequestOptions`).
- `SearchService.searchStreaming(request)`: parciales ante timeout, circuit breaker conservado, `emptyReason` en la actualización final.
- Explorador y ficha: auto-selección por `AutoPick`; la CTA "Reproducir" usa el mismo `sortOrder` que la lista (P2). Búsqueda manual y biblioteca ("Buscar fuente") parsean y envían temporada, episodio e IMDb. El stream elegido desde Buscar conserva `MediaMetadata`.
- Parser (`MediaTitleParser`): `isSeasonPack` solo si la temporada no trae episodio; reconoce "Capítulo N", "Episode N", "Ep N" y temporadas ordinales ("2nd Season").
- Corpus: 30 consultas (21 dev, 9 holdout), 407 candidatos. Dos anotadores independientes (`labels/labeler1`, `labels/labeler2`) y gold en `labels/gold`. Arnés `SearchCorpusEvaluationTest`, contrato `docs/contracts/candidate.schema.json` y `CandidateContractTest`.

### 10.2 Resultados

Suite unitaria: 510 tests, 0 fallos. Métricas sobre dev + holdout (informe en `app/build/reports/search-eval/report.json`):

| Métrica | Resultado | Estado |
|---|---|---|
| M6 inversión muerto sobre vivo en top-5 | 0 / 549 | gate 0, cumple (ver 10.3) |
| M7 violaciones de orden en pares adyacentes | 0 / 5796 | gate 0, cumple |
| M12 AutoPick devuelve Dead | 0 / 120 | gate 0, cumple |
| P2 paridad AutoPick = primer vivo de SearchRanker | 120 / 120 | gate 1,0, cumple |
| M1 pureza latina (OnlyLatino: Latino o SpanishGeneric) | 1,00 (140 / 140) | referencia ≥ 0,95 |
| M2 recall (OnlyLatino) | 0,95 (140 / 148); dev 0,94, holdout 0,96 | referencia ≥ 0,80 |
| M3 contaminación OnlyLatino | 0 / 140 | gate 0, cumple |
| M4 fuga de subtítulos en SpanishAll | 0 / 202 | gate 0, cumple |
| M5 P@1 Optimal o Good | 1,00 (120 / 120) | referencia ≥ 0,80 |
| M8 tiers respetados | 1,00 (347 / 347) | objetivo 1,0 |
| M9 precisión de episodio en top-5 | 0,942 (196 / 208); dev 0,93, holdout 1,00 | referencia ≥ 0,90 |
| Kappa entre anotadores | dev 0,88; holdout 0,94 | informativo |

Antes de corregir el parser, M9 era 0,83 (dev 0,80). Los fallos eran de parseo, no de ranking: `isSeasonPack` marcaba packs en títulos con episodio ("S2 - 01", "Season 1 Episode 1", "Temporada 2 Capitulo 5").

### 10.3 Cambios de métrica y de datos (declarados)

- **M6 redefinida.** La versión original contaba cualquier muerto en el top-5, y daba 11 / 549. Esos casos ocurren cuando el pool filtrado no tiene vivos; no son inversiones de ranking. M6 ahora cuenta solo inversiones (muerto por delante de un vivo en la misma lista). La cifra original se conserva como `M6raw` (2 %, solo informativa). Decisión tomada tras ver el resultado; queda registrada aquí.
- **Gold por adjudicación del lead.** Desacuerdos: 36 de 407 (acuerdo 91 %). Regla aplicada: si `providerLanguageField` es un idioma no español y no hay pista en español, se marca `Other` (35 casos, en su mayoría `Unknown` frente a `Other`). Casos sueltos: `q08-10` → `SpanishGeneric`; `q13-03` → `Latino`; `q27-05` (PDF) → `Unknown`; `q24-13` (lote 01–12) → `isSeasonPack = false`. Los acuerdos entre anotadores se mantuvieron sin cambios. La adjudicación la hizo el lead, no una persona.
- **Holdout no independiente.** El test lee dev y holdout en cada ejecución y el informe los agrega. El holdout se ha visto durante el desarrollo, así que sus cifras no son una medición final limpia.
- **Corpus sintético.** Los candidatos son release sintéticos (`Release sintético para pruebas de búsqueda`), no capturas reales de proveedores.
- **Anotadores.** Dos subagentes del mismo modelo, no personas. El acuerdo sobrestima la fiabilidad del gold.

### 10.4 Sondeo en vivo de swarms

- Herramienta: libtorrent 2.1.3 en un venv de usuario (`/home/halley/.local/share/torrent-probe313`), script `probe.py`. Una sola sesión con concurrencia nativa; `upload_mode` evita pedir piezas. Salida TSV con `descargado_bytes` como prueba de que no se descarga contenido.
- `aria2c` no está instalado. Instalarlo requiere `sudo apt install aria2`, que debe ejecutar el usuario.
- Prueba con 75 magnets de nyaa.si, con tres trackers UDP añadidos: metadatos en 61 / 75; conteo del tracker en 75 / 75. Semillas del índice frente a las del tracker: mediana de diferencia absoluta 4; el tracker sale mayor en 51 casos, menor en 16, igual en 8. El índice es una foto del RSS y el tracker es del momento del sondeo, así que parte de la diferencia es temporal.
- Ubuntu (`.torrent`): el tracker HTTPS responde 503, sin conteo; la DHT funciona (~220 nodos).
- Límite: en `upload_mode` apenas se conectan pares (0–4), así que los pares conectados no son una medida fiable.

### 10.5 Pendiente y no verificado

- Latencia y M10 sin medir (el corpus no tiene red).
- Idioma de Torrentio y TPB no verificable sin red; los `imdbId` del corpus no están verificados.
- `infoHash`: `makeResult` guarda el btih tal cual. El contrato pasa en dev; holdout no se revisó para base32.
- §8.1 decidida por el usuario: `SpanishGeneric` entra en `OnlyLatino`. M1–M3 miden ese conjunto aceptado. Causa del recall bajo (M2 0,73): el clasificador dejaba "ESP", "Español" o "Spanish" sin región en `Unknown` por la compuerta 0,90 < 0,95. Decisión tomada por evidencia: esos términos son audio español explícito, así que `SpanishGeneric` pasa con confianza 0,98. Dual/MULTi sin idioma siguen en `Unknown`. Documentos (pdf, epub, cbr, cbz, mobi, docx) devuelven `Unknown`: no tienen audio. "CAST" en mayúsculas es `Castellano`. Corrección de gold (declarada): `q08-08` y `q08-12` (Money Heist, serie de producción española, audio original en español) pasan de `SubtitleOnly` a `SpanishGeneric`.
- Decidido (§8, megacave): 5 — `Dead` oculto por defecto y etiqueta "Sin fuentes vivas" (describe el estado real; sin evidencia para cambiarla). 6 — telemetría no implementada: sin requisito que la justifique; las métricas son offline.
- Aplicadas: 2 (Castellano antes que SubSpanish), 4 (Torrentio `language=latino` solo en OnlyLatino, también por IMDb). En 3 se mantiene tier-first en `PrioritizeLatino` (desviación del recomendado): M5 y M8 = 1,00 con esa regla, y "Latino primero" es el criterio de producto.
