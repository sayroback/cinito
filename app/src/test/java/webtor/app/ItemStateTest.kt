package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemStateTest {

    private enum class WatchCase { Fresh, InProgress, Done }

    private val refs = listOf(ItemRef.Torrent("t1"), ItemRef.Local("lf:abc"))

    /** Producto completo de estados: 2·5·3·3·2·3·2·2·2 = 4320 combinaciones. */
    private fun allFacts(): Sequence<ItemFacts> = sequence {
        for (ref in refs) for (bytes in BytesPhase.values()) for (av in Availability.values())
            for (intent in Intent.values()) for (dead in listOf(false, true))
                for (w in WatchCase.values()) for (cast in listOf(false, true))
                    for (use in listOf(false, true)) for (hist in listOf(false, true)) {
                        yield(
                            ItemFacts(
                                ref = ref,
                                bytes = bytes,
                                downloadPercent = 42,
                                sizeBytes = 2_469_606_195L,
                                positionMs = if (w == WatchCase.InProgress) 2_160_000L else 0L,
                                durationMs = if (w == WatchCase.InProgress) 5_400_000L else 0L,
                                watched = w == WatchCase.Done,
                                intent = intent,
                                pinDead = dead,
                                availability = av,
                                castActive = cast,
                                inUse = use,
                                inHistory = hist,
                            ),
                        )
                    }
    }

    private val englishOrSymbols = listOf(
        "Paused", "Waiting", "Seeding", "peers", "seeders", "↑", "✗", "✓", "⬇", "infohash", "torrent",
    )

    @Test
    fun productCoversAll4320States() {
        assertEquals(4320, allFacts().count())
    }

    @Test
    fun descriptionInvariantsOverWholeProduct() {
        allFacts().forEach { f ->
            val s = ItemState.of(f)
            val d = s.stateDescription
            assertTrue("≤3 partes: $d", d.split(". ").size <= 3)
            englishOrSymbols.forEach { assertFalse("'$it' en «$d»", d.contains(it)) }
            ItemStateText.FORBIDDEN.forEach { assertFalse("'$it' en «$d»", d.contains(it)) }
            if (f.effectiveBytes != BytesPhase.None || f.intent != Intent.None || f.watched || f.positionMs > 0) {
                assertTrue("descripción vacía para $f", d.isNotBlank())
            }
            if (f.availability != Availability.Available) assertTrue(d.startsWith("No disponible"))
            if (f.intent == Intent.Pinned && f.pinDead) assertTrue(d.contains("Buscar otra"))
            if (f.inUse) assertTrue(d.contains("en uso"))
            // Visto/progreso aparecen siempre; nunca tapan el origen/disponibilidad.
            if (f.watched) assertTrue(d.contains("Visto"))
            if (f.positionMs > 0 && !f.watched) assertTrue(d.contains("Visto al 40 %, quedan 54 minutos"))
            if (f.ref is ItemRef.Local && f.availability == Availability.Available) {
                assertTrue(d.startsWith("De tu carpeta, disponible sin conexión"))
            }
        }
    }

    @Test
    fun acceptanceExample() {
        val f = ItemFacts(ref = ItemRef.Local("lf:1"))
        // 920 s de 2300 s: 40 %, quedan 23 min.
        val g = f.copy(positionMs = 1_000L * 920, durationMs = 1_000L * 2_300)
        assertEquals(
            "De tu carpeta, disponible sin conexión. Visto al 40 %, quedan 23 minutos",
            ItemState.of(g).stateDescription,
        )
    }

    @Test
    fun oneIndicatorPerChannel() {
        allFacts().forEach { f ->
            val s = ItemState.of(f)
            assertEquals(f.watched, s.watch == WatchIndicator.Check)
            assertEquals(
                !f.watched && f.positionMs > 0 && f.durationMs > 0,
                s.watch == WatchIndicator.Bar,
            )
            val expectedDisk = when {
                f.effectiveBytes == BytesPhase.None -> DiskIndicator.None
                f.availability != Availability.Available -> DiskIndicator.Unavailable
                else -> when (f.effectiveBytes) {
                    BytesPhase.Downloading -> DiskIndicator.Downloading
                    BytesPhase.Paused -> DiskIndicator.Paused
                    BytesPhase.Error -> DiskIndicator.Error
                    else -> DiskIndicator.Done
                }
            }
            assertEquals(expectedDisk, s.disk)
            assertEquals(
                when (f.intent) {
                    Intent.None -> IntentGlyph.None
                    Intent.MyList -> IntentGlyph.Bookmark
                    Intent.Pinned -> IntentGlyph.PushPin
                },
                s.intentGlyph,
            )
            // El visto nunca tapa el canal de bytes.
            if (f.watched && f.effectiveBytes == BytesPhase.Verified && f.availability == Availability.Available) {
                assertEquals(DiskIndicator.Done, s.disk)
            }
        }
    }

    @Test
    fun unavailableKeepsFocusSemantics() {
        allFacts().filter { it.availability != Availability.Available }.forEach { f ->
            val s = ItemState.of(f)
            assertEquals(ItemIcon.Unavailable, s.icon)
            assertTrue(s.dimPoster)
            assertTrue(s.badges.contains("No disponible"))
            assertFalse(MenuAction.Play in s.menuActions)
            assertFalse(MenuAction.CastToTv in s.menuActions)
            assertEquals(
                f.availability == Availability.NoAccess &&
                    (f.ref is ItemRef.Local || f.effectiveBytes != BytesPhase.None),
                MenuAction.GrantFolderAccess in s.menuActions,
            )
        }
        allFacts().filter { it.availability == Availability.Available }
            .forEach { assertFalse(ItemState.of(it).dimPoster) }
    }

    @Test
    fun localMenuIsClosedSet() {
        val forbidden = setOf(
            MenuAction.DeleteDownload, MenuAction.SearchVersion, MenuAction.ToggleWatched,
            MenuAction.Details, MenuAction.RemoveFromHistory,
        )
        allFacts().filter { it.ref is ItemRef.Local }.forEach { f ->
            val s = ItemState.of(f)
            assertTrue((s.menuActions.toSet() intersect forbidden).isEmpty())
            assertTrue("≤6 entradas", s.menu.size <= 6)
            assertEquals(MenuAction.RemoveFromLibrary, s.menu.last().action)
            assertEquals("El archivo sigue en tu teléfono", s.menu.last().consequence)
            assertEquals(ActionClass.Reversible, s.menu.last().actionClass)
            assertTrue(s.menu.none { it.blockedReason != null }) // Quitar no se bloquea con Cast
            assertEquals(1, s.menu.count { it.destructive })
            s.menu.forEach { e ->
                assertFalse(e.label.contains("Descargar"))
                assertFalse(e.label.contains("Borrar"))
            }
            // Bytes de motor no influyen en un local.
            assertEquals(s, ItemState.of(f.copy(bytes = BytesPhase.Verified)).copy(facts = f))
        }
    }

    @Test
    fun localAvailableMenuExactOrder() {
        val s = ItemState.of(ItemFacts(ItemRef.Local("lf:1")))
        assertEquals(
            listOf("Reproducir", "Transmitir a TV", "Buscar datos", "Mi lista", "Quitar de la biblioteca"),
            s.menu.map { it.label },
        )
        val inList = ItemState.of(ItemFacts(ItemRef.Local("lf:1"), intent = Intent.MyList))
        assertEquals("Quitar de Mi lista", inList.menu[3].label)
    }

    @Test
    fun torrentMenuMatchesV1PlusDeleteDownload() {
        val s = ItemState.of(
            ItemFacts(ItemRef.Torrent("t"), bytes = BytesPhase.Verified, inHistory = true),
        )
        assertEquals(
            listOf(
                MenuAction.Play, MenuAction.CastToTv, MenuAction.ToggleMyList,
                MenuAction.ToggleWatched, MenuAction.Details,
                MenuAction.RemoveFromHistory, MenuAction.DeleteDownload,
            ),
            s.menuActions,
        )
        val del = s.menu.last()
        assertEquals(ActionClass.Irreversible, del.actionClass)
        assertTrue(del.destructive)
    }

    @Test
    fun torrentMenuInvariantsOverProduct() {
        allFacts().filter { it.ref is ItemRef.Torrent }.forEach { f ->
            val s = ItemState.of(f)
            val hasFile = f.bytes != BytesPhase.None
            assertEquals(hasFile, MenuAction.DeleteDownload in s.menuActions)
            assertEquals(!hasFile, MenuAction.SearchVersion in s.menuActions)
            assertEquals(f.inHistory, MenuAction.RemoveFromHistory in s.menuActions)
            // Destructivas siempre al final.
            val firstDestructive = s.menu.indexOfFirst { it.destructive }
            if (firstDestructive >= 0) assertTrue(s.menu.drop(firstDestructive).all { it.destructive })
            // La guarda de uso anuncia causa, no oculta ni deshabilita.
            s.menu.firstOrNull { it.action == MenuAction.DeleteDownload }?.let {
                assertEquals(f.inUse, it.blockedReason != null)
            }
            assertTrue(s.menu.none { it.label.contains("Archivo local") || it.label.contains("Enviar a TV") })
        }
    }

    @Test
    fun badgesAndSubtitle() {
        allFacts().forEach { f ->
            val s = ItemState.of(f)
            val downloaded = "Descargado" in s.badges
            val onPhone = "En este teléfono" in s.badges
            // Chip de bytes solo con bytes verificados reales.
            assertEquals(
                f.effectiveBytes == BytesPhase.Verified && f.ref is ItemRef.Torrent,
                downloaded,
            )
            assertEquals(
                f.effectiveBytes == BytesPhase.Verified && f.ref is ItemRef.Local,
                onPhone,
            )
            assertEquals(f.intent == Intent.MyList, "Mi lista" in s.badges)
            assertEquals(f.intent == Intent.Pinned, "Versión fijada" in s.badges)
            assertTrue(s.badges.size <= 4)
            if (f.ref is ItemRef.Local) assertEquals("De tu carpeta · 2,3 GB", s.subtitle)
            if (f.ref is ItemRef.Torrent && f.bytes == BytesPhase.Verified) {
                assertEquals("Descargado en CiniTo · 2,3 GB", s.subtitle)
            }
            ItemStateText.FORBIDDEN.forEach { assertFalse(s.subtitle.contains(it)) }
        }
    }

    @Test
    fun iconPriority() {
        fun icon(f: ItemFacts) = ItemState.of(f).icon
        val t = ItemRef.Torrent("t")
        assertEquals(ItemIcon.None, icon(ItemFacts(t)))
        assertEquals(ItemIcon.MyList, icon(ItemFacts(t, intent = Intent.MyList)))
        assertEquals(ItemIcon.Pinned, icon(ItemFacts(t, intent = Intent.Pinned)))
        assertEquals(ItemIcon.Downloading, icon(ItemFacts(t, bytes = BytesPhase.Downloading, intent = Intent.Pinned)))
        assertEquals(ItemIcon.DownloadPaused, icon(ItemFacts(t, bytes = BytesPhase.Paused)))
        assertEquals(ItemIcon.DownloadError, icon(ItemFacts(t, bytes = BytesPhase.Error)))
        assertEquals(ItemIcon.Downloaded, icon(ItemFacts(t, bytes = BytesPhase.Verified)))
        assertEquals(ItemIcon.FromFolder, icon(ItemFacts(ItemRef.Local("lf:1"))))
        assertEquals(
            ItemIcon.Unavailable,
            icon(ItemFacts(t, bytes = BytesPhase.Verified, availability = Availability.Missing)),
        )
    }

    @Test
    fun primaryActionPrecedence() {
        fun r(t: TitlePlayFacts) = PrimaryActionResolver.resolve(t)
        assertEquals("Buscar versión", r(TitlePlayFacts()).label)
        assertEquals(
            "Reproducir · 720p, por internet",
            r(TitlePlayFacts(hasLastSource = true, lastSourceQuality = "720p")).label,
        )
        val pinned = TitlePlayFacts(
            hasPinned = true, pinnedQuality = "1080p", hasLastSource = true, lastSourceQuality = "720p",
        )
        assertEquals("Reproducir · 1080p, por internet", r(pinned).label)
        assertEquals(PrimaryKind.PlayPinned, r(pinned).kind)
        // Pin muerto cae a la última, luego a buscar.
        assertEquals(PrimaryKind.PlayLast, r(pinned.copy(pinDead = true)).kind)
        assertEquals(
            PrimaryKind.SearchVersion,
            r(pinned.copy(pinDead = true, hasLastSource = false)).kind,
        )
        // Teléfono gana a todo.
        val phone = r(pinned.copy(hasPhoneCopy = true))
        assertEquals(PrimaryKind.PlayOnPhone, phone.kind)
        assertEquals("Reproducir", phone.label)
        assertEquals("Reproducir desde el teléfono", phone.onClickLabel)
        assertEquals("Reproducir · por internet", r(TitlePlayFacts(hasPinned = true)).label)
    }

    @Test
    fun primaryActionWithCast() {
        val cast = TitlePlayFacts(hasPhoneCopy = true, castActive = true)
        assertEquals("Reproducir en TV", PrimaryActionResolver.resolve(cast).label)
        assertEquals("Reproducir en la TV", PrimaryActionResolver.resolve(cast).onClickLabel)
        assertEquals(
            "Reproducir en TV",
            PrimaryActionResolver.resolve(TitlePlayFacts(hasPinned = true, castActive = true)).label,
        )
        // Sin nada que reproducir, Cast no cambia «Buscar versión».
        assertEquals(
            "Buscar versión",
            PrimaryActionResolver.resolve(TitlePlayFacts(castActive = true)).label,
        )
    }

    @Test
    fun primaryActionExhaustive() {
        val b = listOf(false, true)
        for (phone in b) for (pin in b) for (dead in b) for (last in b) for (cast in b) {
            val p = PrimaryActionResolver.resolve(
                TitlePlayFacts(phone, pin, dead, "1080p", last, "720p", cast),
            )
            val expected = when {
                phone -> PrimaryKind.PlayOnPhone
                pin && !dead -> PrimaryKind.PlayPinned
                last -> PrimaryKind.PlayLast
                else -> PrimaryKind.SearchVersion
            }
            assertEquals(expected, p.kind)
            ItemStateText.FORBIDDEN.forEach { assertFalse(p.label.contains(it)) }
            if (cast && expected != PrimaryKind.SearchVersion) assertEquals("Reproducir en TV", p.label)
        }
    }

    @Test
    fun copyResolution() {
        assertEquals(CopyChoice.None, CopyResolver.choose(emptyList()))
        val a = CopyCandidate("a", progressMs = 0, isPinned = false, updatedAt = 10)
        val b = CopyCandidate("b", progressMs = 0, isPinned = true, updatedAt = 5)
        val c = CopyCandidate("c", progressMs = 5_000, isPinned = false, updatedAt = 1)
        assertEquals(CopyChoice.Winner(a), CopyResolver.choose(listOf(a)))
        // progreso > pin > reciente
        assertEquals(CopyChoice.Winner(c), CopyResolver.choose(listOf(a, b, c)))
        assertEquals(CopyChoice.Winner(b), CopyResolver.choose(listOf(a, b)))
        val d = a.copy(key = "d", updatedAt = 99)
        assertEquals(CopyChoice.Winner(d), CopyResolver.choose(listOf(a, d)))
        // Empate total → selector.
        val e = a.copy(key = "e")
        val tied = CopyResolver.choose(listOf(a, e))
        assertTrue(tied is CopyChoice.Ambiguous)
        assertEquals(setOf("a", "e"), (tied as CopyChoice.Ambiguous).tied.map { it.key }.toSet())
        // Orden de entrada no importa.
        assertEquals(CopyChoice.Winner(c), CopyResolver.choose(listOf(c, b, a)))
    }

    @Test
    fun formatSizeUsesSpanishDecimalComma() {
        assertEquals("2,3 GB", ItemStateText.formatSize(2_469_606_195L))
        assertEquals("850 MB", ItemStateText.formatSize(850L * 1024 * 1024))
        assertEquals("4,0 GB", ItemStateText.formatSize(4L * 1024 * 1024 * 1024))
        assertEquals("", ItemState.of(ItemFacts(ItemRef.Torrent("t"))).subtitle)
    }

    @Test
    fun descriptionDownloadStates() {
        val t = ItemRef.Torrent("t")
        assertEquals(
            "Descargando con CiniTo, 42 %",
            ItemState.of(ItemFacts(t, bytes = BytesPhase.Downloading, downloadPercent = 42)).stateDescription,
        )
        assertEquals(
            "Descarga en pausa, 42 %",
            ItemState.of(ItemFacts(t, bytes = BytesPhase.Paused, downloadPercent = 42)).stateDescription,
        )
        assertEquals(
            "Error en la descarga",
            ItemState.of(ItemFacts(t, bytes = BytesPhase.Error)).stateDescription,
        )
        assertEquals(
            "Esta versión ya no responde · Buscar otra",
            ItemState.of(ItemFacts(t, intent = Intent.Pinned, pinDead = true)).stateDescription,
        )
    }
}
