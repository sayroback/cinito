package org.cinito.online.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

// Layout tokens for the Library redesign. See docs/LIBRARY_REDESIGN.md §6.6.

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
    val transportPrimary = 56.dp
}

object CinemaRadius {
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val poster = 10.dp                          // pósters y chips, herencia de CatalogPosterCard (§3.2)
    val pill = RoundedCornerShape(percent = 50)
}
