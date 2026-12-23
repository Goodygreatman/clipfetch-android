package app.clipfetch.downloader

import android.app.Application
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ClipFetchApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val engineReady = CompletableDeferred<Result<Unit>>()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@ClipFetchApp)
                FFmpeg.getInstance().init(this@ClipFetchApp)
                engineReady.complete(Result.success(Unit))
            } catch (t: Throwable) {
                engineReady.complete(Result.failure(t))
            }
        }
    }
}
