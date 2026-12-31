package com.slesdrafts.slengine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slesdrafts.slengine.engine.Break
import com.slesdrafts.slengine.update.AppUpdate

/** Instead of everything else while the app rests. Updates still work. */
@Composable
internal fun BreakPage(update: AppUpdate?, moves: Boolean, actions: MainActions, nowMs: Long = System.currentTimeMillis()) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(
            Modifier.safeDrawingPadding().padding(28.dp).widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(t("Slengine macht Pause", "Slengine is taking a break"), color = SlesColors.TextPrimary, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(
                if (nowMs < Break.END_MS) t("App und Overlay gehen ab dem 5. Januar wieder.", "The app and the overlay are back on January 5.") else t("Bitte versuche es später noch einmal.", "Please try again later."),
                color = SlesColors.TextSecondary, fontSize = 17.sp, lineHeight = 24.sp, textAlign = TextAlign.Center
            )
            if (update != null && !update.popup) ActionButton(t("Neue Version da", "New version available"), Modifier.padding(top = 12.dp), onClick = actions.onShowUpdate)
        }
        if (update != null && update.popup) UpdateWindow(update, moves, actions)
    }
}
