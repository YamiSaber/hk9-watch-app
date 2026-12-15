package com.hk9.watch

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Home-screen widget: steps, heart rate, last night's sleep and watch battery. Tap opens the app. */
class HomeWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WatchState.attach(context)
        WatchState.hideSuspicious = Prefs(context).hideSuspicious
        manager.updateAppWidget(ids, views(context, texts(context, WatchState.ui.value)))
    }

    private data class Texts(val steps: String, val stepsSub: String, val heart: String, val heartSub: String,
                             val sleep: String, val sleepSub: String, val battery: String, val batterySub: String)

    companion object {
        /** Keeps the widget fresh while the watch service runs. */
        @OptIn(FlowPreview::class)
        fun follow(ctx: Context, scope: CoroutineScope) {
            val app = ctx.applicationContext
            scope.launch {
                WatchState.ui
                    .map { listOf(it.steps, it.history, it.sleep, it.battery, it.charging) }
                    .distinctUntilChanged().debounce(3000)
                    .collect {
                        try {
                            val m = AppWidgetManager.getInstance(app)
                            val ids = m.getAppWidgetIds(ComponentName(app, HomeWidget::class.java))
                            if (ids.isNotEmpty()) {
                                val v = withContext(Dispatchers.Default) { views(app, texts(app, WatchState.ui.value)) }
                                m.updateAppWidget(ids, v)
                            }
                        } catch (e: RuntimeException) { WatchState.log("Widget update failed: ${e.message}") }
                    }
            }
        }

        private fun texts(ctx: Context, st: UiState): Texts {
            val prefs = Prefs(ctx)
            val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
            val today = WatchState.startOfDay()
            val steps = st.steps ?: WatchState.hourlySteps(st.history).sum()
            // Always with the time it was taken, so an old value never looks like one from now.
            val hr = WatchState.display(st.history).filter { it.bpm != null && it.timeMillis >= today }.maxByOrNull { it.timeMillis }
            val night = WatchState.nights(st.sleep).firstOrNull()?.takeIf { System.currentTimeMillis() - it.end < 36 * 3600_000L }
            val batt = WatchState.batteryHistory(prefs).lastOrNull()
            return Texts(
                "%,d".format(steps), "of %,d".format(prefs.stepGoal),
                hr?.bpm?.toString() ?: "–", hr?.let { "bpm · ${tf.format(Date(it.timeMillis))}" } ?: "bpm",
                night?.let { fmtMinutes(it.asleep) } ?: "–", night?.let { "deep ${fmtMinutes(it.deep)}" } ?: "sleep",
                (st.battery ?: batt?.percent)?.let { "$it%" } ?: "–",
                if (st.charging) "charging" else batt?.let { tf.format(Date(it.time)) } ?: "watch",
            )
        }

        private fun views(ctx: Context, t: Texts) = RemoteViews(ctx.packageName, R.layout.home_widget).apply {
            setTextViewText(R.id.w_steps, t.steps); setTextViewText(R.id.w_steps_sub, t.stepsSub)
            setTextViewText(R.id.w_heart, t.heart); setTextViewText(R.id.w_heart_sub, t.heartSub)
            setTextViewText(R.id.w_sleep, t.sleep); setTextViewText(R.id.w_sleep_sub, t.sleepSub)
            setTextViewText(R.id.w_battery, t.battery); setTextViewText(R.id.w_battery_sub, t.batterySub)
            setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 10,
                Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        }
    }
}
