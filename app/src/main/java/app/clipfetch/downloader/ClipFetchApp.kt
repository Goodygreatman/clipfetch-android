package app.clipfetch.downloader

import android.app.Application
import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ClipFetchApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updateMutex = Mutex()

    val engineReady = CompletableDeferred<Result<Unit>>()
    val engineUpdating = MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@ClipFetchApp)
                FFmpeg.getInstance().init(this@ClipFetchApp)
                engineReady.complete(Result.success(Unit))
                // Silently keep yt-dlp fresh once every 24 hours so YouTube/Instagram don't break
                updateEngineIfNeeded(force = false)
            } catch (t: Throwable) {
                engineReady.complete(Result.failure(t))
            }
        }
    }

    suspend fun updateEngineIfNeeded(force: Boolean): YoutubeDL.UpdateStatus? {
        return updateMutex.withLock {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastCheck = prefs.getLong(KEY_LAST_UPDATE_MS, 0L)
            val now = System.currentTimeMillis()
            if (!force && (now - lastCheck) < UPDATE_INTERVAL_MS) {
                return@withLock null
            }
            engineReady.await().getOrElse { return@withLock null }
            engineUpdating.value = true
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    this@ClipFetchApp,
                    YoutubeDL.UpdateChannel.STABLE
                )
                prefs.edit().putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis()).apply()
                status
            } catch (t: Throwable) {
                if (force) throw t
                null
            } finally {
                engineUpdating.value = false
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "clipfetch_prefs"
        private const val KEY_LAST_UPDATE_MS = "last_ytdlp_update_ms"
        private const val UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1000L
    }
}
