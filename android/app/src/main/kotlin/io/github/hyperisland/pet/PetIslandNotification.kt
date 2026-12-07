package io.github.hyperisland.pet

import android.app.BroadcastOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import io.github.hyperisland.R
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val PET_ISLAND_NOTIFICATION_ID = 0x50455444

internal fun isSeparatePetIslandKey(key: String): Boolean {
    val parts = key.split('|', limit = 4)
    return parts.getOrNull(1) == "com.android.systemui" &&
        parts.getOrNull(2)?.toIntOrNull() == PET_ISLAND_NOTIFICATION_ID
}

/** Keeps all care and notification updates serialized in the module app's process. */
internal object PetIslandNotification {
    private const val EXTRA_MODEL = "pet_model"
    private const val ACTION_PREFIX = "io.github.hyperisland.pet.CARE."
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var cachedId = ""
    private var atlas: PetAtlas? = null
    private var postedExpandable: Boolean? = null
    // The native image slots keep the capsule wide enough for the SystemUI overlay.
    private val islandSpace by lazy { Icon.createWithBitmap(Bitmap.createBitmap(96, 48, Bitmap.Config.ARGB_8888)) }
    private val compactMarker by lazy { Icon.createWithBitmap(Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)) }

    fun refresh(context: Context, action: CatCare? = null, feedback: PetCareFeedback? = null): Job {
        val app = context.applicationContext
        work?.cancel()
        return scope.launch {
            try {
                render(app, action, feedback)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("HyperIsland[PetDen]", "Pet notification update failed", error)
            }
        }.also { work = it }
    }

    private suspend fun render(app: Context, action: CatCare?, feedback: PetCareFeedback?) {
        val prefs = FlutterPrefsRepository(app)
        val id = prefs.getString(CatDenSettings.MODEL_ID)
        if (!isSeparateEnabled(prefs, id)) {
            cachedId = ""
            atlas = null
            cancel(app)
            return
        }
        val store = PetModelStore(app)
        val model = withContext(Dispatchers.IO) { store.model(id) }
        if (model == null) {
            cachedId = ""
            atlas = null
            cancel(app)
            return
        }
        if (cachedId != id || atlas == null) {
            atlas = withContext(Dispatchers.IO) { store.atlas(id) }
            cachedId = id
        }
        val sprite = atlas
        if (sprite == null) {
            cancel(app)
            return
        }
        val expandable = prefs.getBoolean(CatDenSettings.EXPANDABLE, CatDenSettings.EXPANDABLE_DEFAULT)
        val quiet = prefs.getBoolean(CatDenSettings.QUIET, CatDenSettings.QUIET_DEFAULT)
        val state = CatDenStore(app, id).read() ?: CatState()
        val displayName = state.nickname ?: model.name
        val idle = sprite.previewBitmap(PetMotion.Idle, null)
        val icon = Icon.createWithBitmap(idle)
        val effectiveAction = action.takeIf { expandable }
        val message = if (effectiveAction != null && feedback != null) app.getString(effectiveAction.message(feedback)) else null

        fun publish(bitmap: Bitmap, feedbackText: String?) {
            val status = app.getString(R.string.pet_den_mini_status, state.fullness, state.mood, state.energy, state.affection)
            val light = if (expandable) panel(app, model.id, displayName, status, bitmap, feedbackText, dark = false) else null
            val dark = if (expandable) panel(app, model.id, displayName, status, bitmap, feedbackText, dark = true) else null
            IslandDispatcher.sendBroadcast(app, IslandRequest(
                title = "",
                content = "",
                focusTitle = displayName,
                focusContent = status,
                icon = compactMarker,
                focusIcon = icon,
                bigIslandLeftImage = islandSpace,
                bigIslandRightImage = islandSpace,
                notifId = PET_ISLAND_NOTIFICATION_ID,
                timeoutSecs = Int.MAX_VALUE,
                firstFloat = false,
                enableFloat = false,
                showNotification = expandable,
                islandOnly = !expandable,
                isOngoing = true,
                clearBeforePost = postedExpandable != expandable,
                contentIntent = if (expandable) null else careIntent(app, model.id, CatCare.Pet),
                preserveStatusBarSmallIcon = false,
                updatable = true,
                focusRemoteViews = light,
                focusNightRemoteViews = dark,
                focusIslandExpandRemoteViews = dark,
                sourcePackage = app.packageName,
                sourceChannelId = "pet_den",
                notificationOnlyAlertOnce = true,
                notificationSilent = true,
            ))
            postedExpandable = expandable
        }

        if (effectiveAction == null) {
            publish(idle, null)
            return
        }
        val motion = effectiveAction.motion()
        val success = feedback == PetCareFeedback.Success
        val animate = expandable && success && !quiet && sprite.isAnimated(motion)
        if (animate) {
            val startedAt = SystemClock.uptimeMillis()
            repeat(5) {
                publish(sprite.previewBitmap(motion, SystemClock.uptimeMillis() - startedAt), message)
                delay(180)
            }
            publish(idle, message)
        } else {
            publish(sprite.previewBitmap(if (success) motion else PetMotion.Idle, null, nudge = true), message)
        }
        delay(2_000)
        publish(idle, null)
    }

    fun handleCare(context: Context, intent: Intent): Job? {
        val app = context.applicationContext
        val id = intent.getStringExtra(EXTRA_MODEL).orEmpty()
        val action = CatCare.entries.firstOrNull { intent.action == ACTION_PREFIX + it.name } ?: return null
        val prefs = FlutterPrefsRepository(app)
        val expandable = prefs.getBoolean(CatDenSettings.EXPANDABLE, CatDenSettings.EXPANDABLE_DEFAULT)
        if (!isSeparateEnabled(prefs, id) || (!expandable && action != CatCare.Pet)) return null
        val result = CatDenStore(app, id).care(action) ?: return null
        return if (expandable) refresh(app, action, result.feedback) else null
    }

    private fun isSeparateEnabled(prefs: FlutterPrefsRepository, id: String) =
        isPetModelId(id) && prefs.getString(CatDenSettings.MODEL_ID) == id &&
            prefs.getBoolean(CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.SHOW_ON_ISLAND_DEFAULT) &&
            CatDenSettings.displayMode(prefs.getString(CatDenSettings.DISPLAY_MODE)) == CatDenSettings.SEPARATE

    private fun panel(
        context: Context, modelId: String, displayName: String, status: String,
        bitmap: Bitmap, feedback: String?, dark: Boolean,
    ) =
        RemoteViews(context.packageName, R.layout.focus_notification_pet_den).apply {
            setImageViewBitmap(R.id.pet_den_sprite, bitmap)
            setTextViewText(R.id.pet_den_name, displayName)
            setTextViewText(R.id.pet_den_status, status)
            setTextViewText(R.id.pet_den_feedback, feedback.orEmpty())
            setViewVisibility(R.id.pet_den_feedback, if (feedback == null) View.INVISIBLE else View.VISIBLE)
            val primary = if (dark) Color.WHITE else 0xff202124.toInt()
            val secondary = if (dark) 0xffc5c8d0.toInt() else 0xff555963.toInt()
            setTextColor(R.id.pet_den_name, primary)
            setTextColor(R.id.pet_den_status, secondary)
            setTextColor(R.id.pet_den_feedback, primary)
            for ((viewId, action) in listOf(
                R.id.pet_den_sprite to CatCare.Pet, R.id.pet_den_feed to CatCare.Feed,
                R.id.pet_den_play to CatCare.Play, R.id.pet_den_rest to CatCare.Rest,
            )) {
                if (action != CatCare.Pet) {
                    setTextColor(viewId, primary)
                    setTextViewText(viewId, context.getString(action.label()))
                }
                setOnClickPendingIntent(viewId, careIntent(context, modelId, action))
            }
        }

    private fun careIntent(context: Context, id: String, action: CatCare): PendingIntent {
        val intent = Intent(context, PetIslandReceiver::class.java).apply {
            this.action = ACTION_PREFIX + action.name
            data = android.net.Uri.parse("hyperisland://pet/$id/${action.name}")
            putExtra(EXTRA_MODEL, id)
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun cancel(context: Context) {
        postedExpandable = null
        val intent = Intent(IslandDispatcher.ACTION_CANCEL).setPackage("com.android.systemui")
            .putExtra(IslandDispatcher.EXTRA_NOTIF_ID, PET_ISLAND_NOTIFICATION_ID)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            context.sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        } else {
            context.sendBroadcast(intent)
        }
    }
}

class PetIslandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val job = if (intent.action == Intent.ACTION_BOOT_COMPLETED) PetIslandNotification.refresh(context)
        else PetIslandNotification.handleCare(context, intent)
        if (job != null) {
            val pending = goAsync()
            job.invokeOnCompletion { pending.finish() }
        }
    }
}
