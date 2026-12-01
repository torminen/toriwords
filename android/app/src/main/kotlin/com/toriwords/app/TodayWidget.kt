package com.toriwords.app

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.toriwords.core.WidgetDisplay
import com.toriwords.designsystem.ToriColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Home-screen due-count widget (product.md §5.14, ui.md §4.12). Reads only the snapshot file, never the database. */
class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            // Read on every (re)composition: updateAll() recomposes a running session instead of calling provideGlance.
            val snapshot = SnapshotFile(context.noBackupFilesDir).read()
            val now = System.currentTimeMillis()
            Content(context, WidgetDisplay.of(snapshot, now, TodayRefresher.offsetMin(now, ZoneId.systemDefault())))
        }
    }

    @Composable
    private fun Content(context: Context, display: WidgetDisplay) {
        val intent = if (display is WidgetDisplay.Due) MainActivity.openReviewIntent(context) else Intent(context, MainActivity::class.java)
        val (headline, detail) = when (display) {
            is WidgetDisplay.Due -> dueText(context, display)
            is WidgetDisplay.Next -> nextText(context, display) to null
            WidgetDisplay.OpenApp -> context.getString(R.string.widget_open_app) to null
        }
        Row(
            GlanceModifier.fillMaxSize().background(BACKGROUND).cornerRadius(16.dp).padding(12.dp)
                .clickable(actionStartActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(ImageProvider(R.drawable.ic_widget_mark), contentDescription = null, modifier = GlanceModifier.size(40.dp))
            Spacer(GlanceModifier.width(16.dp))
            Column {
                Text(headline, style = TextStyle(color = TEXT, fontSize = 16.sp, fontWeight = FontWeight.Medium))
                detail?.let { Text(it, style = TextStyle(color = SECONDARY, fontSize = 13.sp)) }
            }
        }
    }

    /** "12 to review" over "5 new"; a zero part is left out. */
    private fun dueText(context: Context, d: WidgetDisplay.Due): Pair<String, String?> {
        val new = context.getString(R.string.due_new, d.new)
        return if (d.reviews > 0) context.getString(R.string.due_to_review, d.reviews) to new.takeIf { d.new > 0 } else new to null
    }

    private fun nextText(context: Context, n: WidgetDisplay.Next): String {
        if (n.isTomorrow) return context.getString(R.string.next_review_tomorrow)
        val locale = context.resources.configuration.locales[0]
        val date = LocalDate.ofEpochDay(n.day.toLong()).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale))
        return context.getString(R.string.widget_next_review_date, date)
    }

    private companion object {
        val BACKGROUND = ColorProvider(ToriColors.Light.surface, ToriColors.Dark.surface)
        val TEXT = ColorProvider(ToriColors.Light.text, ToriColors.Dark.text)
        val SECONDARY = ColorProvider(ToriColors.Light.textSecondary, ToriColors.Dark.textSecondary)
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}
