// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import helium314.keyboard.clipboard.manager.CaptureResult
import helium314.keyboard.clipboard.manager.ClipboardRepository
import helium314.keyboard.clipboard.manager.ClipboardRepositoryProvider
import helium314.keyboard.clipboard.manager.ClipboardManagerActivity
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RootClipboardService : Service() {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val root = RootAccess()
    private lateinit var store: ClipboardRepository
    private var lastSeen: String? = null
    private var currentUser: Int? = null
    private var lastRootCheck = 0L
    private var pollingStarted = false

    override fun onCreate() {
        super.onCreate()
        store = ClipboardRepositoryProvider.open(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CLEAR -> { store.clearHistory(); updateStatus(getString(R.string.root_clipboard_status_cleared)); notifyState() }
            ACTION_TOGGLE_PAUSE -> {
                prefs().edit { putBoolean(RootClipboardPreferences.PAUSED, !prefs().getBoolean(RootClipboardPreferences.PAUSED, false)) }
                notifyState()
            }
            ACTION_STOP -> {
                prefs().edit { putBoolean(RootClipboardPreferences.ENABLED, false) }
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
            }
        }
        if (!prefs().getBoolean(RootClipboardPreferences.ENABLED, false) ||
            !prefs().getBoolean(RootClipboardPreferences.ROOT_GRANTED, false)) {
            stopSelf(); return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification())
        if (intent?.action == ACTION_CLEAR || intent?.action == ACTION_TOGGLE_PAUSE) return START_STICKY
        val capability = root.check()
        if (!capability.available) {
            updateStatus(capability.detail)
            prefs().edit { putBoolean(RootClipboardPreferences.ROOT_GRANTED, false) }
            notifyState(); stopSelfSafely(); return START_NOT_STICKY
        }
        currentUser = root.currentUser()
        if (!root.clipboard().supported) {
            prefs().edit { putBoolean(RootClipboardPreferences.ENABLED, false) }
            updateStatus(getString(R.string.root_clipboard_status_unsupported))
            notifyState(); stopSelfSafely(); return START_NOT_STICKY
        }
        updateStatus(getString(R.string.root_clipboard_status_running))
        if (!pollingStarted) {
            pollingStarted = true
            worker.scheduleWithFixedDelay(::pollSafely, 0, 1500, TimeUnit.MILLISECONDS)
        }
        return START_STICKY
    }

    private fun pollSafely() = runCatching { poll() }.onFailure {
        updateStatus(getString(R.string.root_clipboard_status_error))
        notifyState()
    }

    private fun poll() {
        if (prefs().getBoolean(RootClipboardPreferences.PAUSED, false)) return
        val now = System.currentTimeMillis()
        if (now - lastRootCheck > 60_000) {
            lastRootCheck = now
            if (!root.check().available) {
                prefs().edit { putBoolean(RootClipboardPreferences.ROOT_GRANTED, false) }
                updateStatus(getString(R.string.root_clipboard_status_root_lost)); notifyState(); stopSelfSafely(); return
            }
        }
        val clipboard = root.clipboard()
        if (!clipboard.supported) {
            prefs().edit { putBoolean(RootClipboardPreferences.ENABLED, false) }
            updateStatus(getString(R.string.root_clipboard_status_unsupported)); notifyState(); stopSelfSafely(); return
        }
        val text = clipboard.text?.takeIf { it != lastSeen } ?: return
        lastSeen = text // suppress capture after switching away from an excluded source app
        val foreground = root.foregroundApp()
        val values = Settings.getValues()
        val input = values?.mInputAttributes
        val target = input?.mTargetApplicationPackageName
        val sameActiveEditor = target != null && target == foreground?.second
        val context = ForegroundAppContext(
            packageName = foreground?.second,
            userId = foreground?.first,
            currentUserId = currentUser,
            passwordField = sameActiveEditor && input.mIsPasswordField,
            incognito = sameActiveEditor && values.mIncognitoModeEnabled,
            noLearning = sameActiveEditor && input.mNoLearning,
        )
        val rejection = ClipboardPrivacyPolicy.rejection(context, text)
        if (rejection != null) {
            updateStatus(getString(R.string.root_clipboard_status_skipped, rejection.name.lowercase().replace('_', ' ')))
            return
        }
        when (store.capture(text, foreground?.second, RootClipboardPreferences.limits(this))) {
            CaptureResult.INSERTED -> updateStatus(getString(R.string.root_clipboard_status_saved))
            CaptureResult.UPDATED_DUPLICATE -> updateStatus(getString(R.string.root_clipboard_status_duplicate))
            CaptureResult.REJECTED_TOO_LARGE -> updateStatus(getString(R.string.root_clipboard_status_too_large))
            CaptureResult.REJECTED_EMPTY -> Unit
        }
    }

    private fun stopSelfSafely() {
        worker.shutdownNow()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        store.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateStatus(value: String) { prefs().edit { putString(RootClipboardPreferences.STATUS, value) } }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, getString(R.string.root_clipboard_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.root_clipboard_channel_summary)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notifyState() { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }

    private fun notification(): Notification {
        val paused = prefs().getBoolean(RootClipboardPreferences.PAUSED, false)
        val open = PendingIntent.getActivity(this, 0, Intent(this, ClipboardManagerActivity::class.java), immutableFlags())
        fun serviceAction(request: Int, action: String) = PendingIntent.getService(
            this, request, Intent(this, RootClipboardService::class.java).setAction(action), immutableFlags(),
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_autocorrect)
            .setContentTitle(getString(if (paused) R.string.root_clipboard_notification_paused else R.string.root_clipboard_notification_title))
            .setContentText(getString(R.string.root_clipboard_notification_summary))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(if (paused) R.string.root_clipboard_resume else R.string.root_clipboard_pause), serviceAction(1, ACTION_TOGGLE_PAUSE))
            .addAction(0, getString(R.string.root_clipboard_clear), serviceAction(2, ACTION_CLEAR))
            .addAction(0, getString(R.string.root_clipboard_stop), serviceAction(3, ACTION_STOP))
            .build()
    }

    private fun immutableFlags() = PendingIntent.FLAG_UPDATE_CURRENT or
        (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)

    companion object {
        private const val CHANNEL_ID = "root_clipboard_monitor"
        private const val NOTIFICATION_ID = 8407
        const val ACTION_TOGGLE_PAUSE = "helium314.keyboard.rootclipboard.PAUSE"
        const val ACTION_CLEAR = "helium314.keyboard.rootclipboard.CLEAR"
        const val ACTION_STOP = "helium314.keyboard.rootclipboard.STOP"

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, RootClipboardService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, RootClipboardService::class.java))
    }
}
