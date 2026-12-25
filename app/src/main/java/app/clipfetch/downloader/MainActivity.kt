package app.clipfetch.downloader

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.clipfetch.downloader.databinding.ActivityMainBinding
import app.clipfetch.downloader.databinding.ItemPresetBinding
import coil.load
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

data class QualityPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val sizeText: String,
    val isAudio: Boolean,
    val maxHeight: Int?,
)

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentInfo: VideoInfo? = null
    private var currentUrl: String = ""
    private var currentPresets: List<QualityPreset> = emptyList()
    private var selectedPreset: QualityPreset? = null
    private var lastSavedMedia: SavedMedia? = null
    private var isFetching = false
    private var isDownloading = false
    private var pendingDownloadAfterPermission = false

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingDownloadAfterPermission) {
            pendingDownloadAfterPermission = false
            startDownload()
        } else if (!granted) {
            pendingDownloadAfterPermission = false
            showError("Storage permission is needed on Android 7–9 to save videos to your Gallery.")
        }
    }

    private val platformPatterns: List<Pair<Regex, String>> = listOf(
        Regex("""(?:^|\.)(?:youtube\.com|youtu\.be|youtube-nocookie\.com)$""", RegexOption.IGNORE_CASE) to "YouTube",
        Regex("""(?:^|\.)(?:facebook\.com|fb\.watch|fb\.com)$""", RegexOption.IGNORE_CASE) to "Facebook",
        Regex("""(?:^|\.)(?:instagram\.com|instagr\.am)$""", RegexOption.IGNORE_CASE) to "Instagram",
        Regex("""(?:^|\.)(?:tiktok\.com|vm\.tiktok\.com|vt\.tiktok\.com)$""", RegexOption.IGNORE_CASE) to "TikTok",
        Regex("""(?:^|\.)(?:twitter\.com|x\.com|t\.co)$""", RegexOption.IGNORE_CASE) to "X",
        Regex("""(?:^|\.)(?:reddit\.com|redd\.it|v\.redd\.it)$""", RegexOption.IGNORE_CASE) to "Reddit",
        Regex("""(?:^|\.)vimeo\.com$""", RegexOption.IGNORE_CASE) to "Vimeo",
        Regex("""(?:^|\.)(?:pinterest\.com|pin\.it)$""", RegexOption.IGNORE_CASE) to "Pinterest",
        Regex("""(?:^|\.)(?:twitch\.tv|clips\.twitch\.tv)$""", RegexOption.IGNORE_CASE) to "Twitch",
        Regex("""(?:^|\.)(?:threads\.net|threads\.com)$""", RegexOption.IGNORE_CASE) to "Threads",
        Regex("""(?:^|\.)(?:dailymotion\.com|dai\.ly)$""", RegexOption.IGNORE_CASE) to "Dailymotion",
        Regex("""(?:^|\.)soundcloud\.com$""", RegexOption.IGNORE_CASE) to "SoundCloud",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()
        observeEngineStatus()
        setupListeners()
        handleIncomingIntent(intent)
    }

    private fun applySystemBarInsets() {
        // Prevent content from overlapping the status bar or gesture bar on Android 15/16 edge-to-edge
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
    }

    private fun observeEngineStatus() {
        val app = application as ClipFetchApp
        lifecycleScope.launch {
            app.engineUpdating.collectLatest { updating ->
                binding.updateEngineBtn.isEnabled = !updating
                binding.updateEngineBtn.text = if (updating) {
                    "Updating…"
                } else {
                    getString(R.string.action_update) + " engine"
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun setupListeners() {
        binding.urlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateInputUi()
            }
        })

        binding.urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard()
                fetchInfo(binding.urlInput.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.pasteBtn.setOnClickListener {
            hideError()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val extracted = extractFirstUrl(clipText)
            if (extracted.isNotBlank() && isValidWebUrl(extracted)) {
                binding.urlInput.setText(extracted)
                binding.urlInput.setSelection(extracted.length)
                hideKeyboard()
                fetchInfo(extracted)
            } else if (clipText.isBlank()) {
                binding.detectedHint.text = "Clipboard is empty — copy a video link first."
            } else {
                binding.urlInput.setText(clipText.trim())
                binding.urlInput.setSelection(binding.urlInput.text.length)
            }
        }

        binding.clearBtn.setOnClickListener {
            binding.urlInput.setText("")
            hideError()
            binding.urlInput.requestFocus()
        }

        binding.fetchBtn.setOnClickListener {
            hideKeyboard()
            fetchInfo(binding.urlInput.text?.toString().orEmpty())
        }

        binding.dismissErrorBtn.setOnClickListener {
            hideError()
        }

        binding.downloadBtn.setOnClickListener {
            if (needsLegacyStoragePermission()) {
                pendingDownloadAfterPermission = true
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                startDownload()
            }
        }

        binding.openFileBtn.setOnClickListener {
            val saved = lastSavedMedia ?: return@setOnClickListener
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(saved.uri, saved.mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Saved in ${saved.folderLabel}", Toast.LENGTH_LONG).show()
            }
        }

        binding.shareFileBtn.setOnClickListener {
            val saved = lastSavedMedia ?: return@setOnClickListener
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = saved.mimeType
                putExtra(Intent.EXTRA_STREAM, saved.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share video"))
        }

        binding.updateEngineBtn.setOnClickListener {
            updateEngine()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val url = extractFirstUrl(shared)
            if (isValidWebUrl(url)) {
                binding.urlInput.setText(url)
                binding.urlInput.setSelection(url.length)
                fetchInfo(url)
            }
        }
    }

    private fun needsLegacyStoragePermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
    }

    private fun updateInputUi() {
        val raw = binding.urlInput.text?.toString()?.trim().orEmpty()
        binding.clearBtn.visibility = if (raw.isNotEmpty()) View.VISIBLE else View.GONE
        binding.pasteBtn.visibility = if (raw.isEmpty()) View.VISIBLE else View.GONE

        val platform = detectPlatform(raw)
        if (platform != null && raw.length > 8) {
            binding.detectedHint.text = "● $platform link detected"
            binding.detectedHint.setTextColor(ContextCompat.getColor(this, R.color.accent))
        } else {
            binding.detectedHint.text = getString(R.string.default_status)
            binding.detectedHint.setTextColor(ContextCompat.getColor(this, R.color.ink_muted))
        }
    }

    private fun extractFirstUrl(text: String): String {
        val match = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE).find(text)
        return match?.value?.trimEnd('.', ',', ';', '!', '?', ')') ?: text.trim()
    }

    private fun isValidWebUrl(raw: String): Boolean {
        val uri = try {
            Uri.parse(raw)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (host == "localhost" || host.endsWith(".local")) return false
        return host.contains(".")
    }

    private fun detectPlatform(raw: String): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        val host = try {
            Uri.parse(candidate).host?.lowercase(Locale.ROOT) ?: return null
        } catch (_: Exception) {
            return null
        }
        if (host == "localhost" || host.endsWith(".local") || Regex("""^[\d.]+$""").matches(host)) {
            return null
        }
        for ((regex, label) in platformPatterns) {
            if (regex.containsMatchIn(host)) return label
        }
        val short = host.removePrefix("www.").removePrefix("m.").substringBefore('.')
        return if (short.length >= 2 && short.all { it.isLetterOrDigit() || it == '-' }) {
            short.replaceFirstChar { it.uppercase() }
        } else {
            null
        }
    }

    private fun showError(message: String) {
        binding.errorText.text = message
        binding.errorCard.visibility = View.VISIBLE
    }

    private fun hideError() {
        binding.errorCard.visibility = View.GONE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.urlInput.windowToken, 0)
    }

    private fun buildBaseRequest(url: String): YoutubeDLRequest {
        return YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--no-update")
            addOption("--remote-components", "ejs:github")
        }
    }

    private fun shouldRetryWithEngineUpdate(t: Throwable): Boolean {
        val low = t.message.orEmpty().lowercase(Locale.ROOT)
        return "older than 90 days" in low ||
            "http error 403" in low ||
            "unable to extract" in low ||
            "nsig" in low ||
            "signature" in low ||
            "requested format is not available" in low ||
            "sabr" in low
    }

    private fun extractRealErrorLine(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // Always prioritize the actual ERROR: line over WARNING: notices
        val errorLine = lines.lastOrNull { it.startsWith("ERROR:", ignoreCase = true) }
        if (errorLine != null) {
            return errorLine.replace(Regex("""^ERROR:\s*(\[[^\]]+\]\s*)?""", RegexOption.IGNORE_CASE), "").trim()
        }
        // Drop any WARNING: lines and their indented continuation lines
        val filtered = mutableListOf<String>()
        var skippingWarning = false
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("WARNING:", ignoreCase = true)) {
                skippingWarning = true
                continue
            }
            if (skippingWarning && (line.startsWith(" ") || line.startsWith("\t") || trimmed.startsWith("It is strongly") || trimmed.startsWith("Run \"yt-dlp") || trimmed.startsWith("update."))) {
                continue
            }
            skippingWarning = false
            filtered.add(trimmed)
        }
        return filtered.joinToString(" ").trim()
    }

    private fun humanizeError(t: Throwable): String {
        val raw = t.message.orEmpty()
        val low = raw.lowercase(Locale.ROOT)
        return when {
            "drm" in low || "widevine" in low -> "This video is DRM-protected and can't be downloaded."
            "sign in to confirm you" in low || "not a bot" in low ->
                "YouTube asked for bot verification on this connection. Try switching between Wi-Fi/mobile data or tap Update engine and retry."
            "private" in low || "login" in low || "members-only" in low || "cookies" in low ->
                "This video is private or requires signing in. ClipFetch only supports public videos."
            "unsupported url" in low ->
                "This link isn't supported yet. Make sure you copied a direct link to a video post or reel."
            "unavailable" in low || "404" in low || "removed" in low || "deleted" in low ->
                "This video is unavailable, deleted, or restricted."
            "429" in low || "rate limit" in low || "too many requests" in low ->
                "This platform temporarily limited requests. Please wait a minute and try again."
            "http error 403" in low ->
                "The video server blocked this request (403). Tap Update engine and try again."
            "unknownhost" in low || "unable to resolve" in low || "network is unreachable" in low || "failed to connect" in low ->
                "No internet connection or couldn't reach that website."
            else -> extractRealErrorLine(raw).take(220)
                .ifBlank { "Download failed. Tap Update engine in the top corner and try again." }
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    private fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun estimateVideoSize(formats: List<VideoFormat>, maxHeight: Int, durationSec: Int): Long {
        var bestVideo = 0L
        var bestAudio = 0L
        var bestCombined = 0L
        for (f in formats) {
            val h = f.height
            val vc = f.vcodec ?: "none"
            val ac = f.acodec ?: "none"
            val size = when {
                f.fileSize > 0 -> f.fileSize
                f.fileSizeApproximate > 0 -> f.fileSizeApproximate
                durationSec > 0 && f.tbr > 0 -> ((f.tbr * 1000.0 / 8.0) * durationSec).toLong()
                else -> 0L
            }
            if (vc != "none" && ac == "none" && h in 1..maxHeight) {
                if (size > bestVideo) bestVideo = size
            } else if (vc == "none" && ac != "none") {
                if (size > bestAudio) bestAudio = size
            } else if (vc != "none" && ac != "none" && h in 1..maxHeight) {
                if (size > bestCombined) bestCombined = size
            }
        }
        return when {
            bestVideo > 0 && bestAudio > 0 -> bestVideo + bestAudio
            bestCombined > 0 -> bestCombined
            else -> bestVideo
        }
    }

    private fun buildPresets(info: VideoInfo): List<QualityPreset> {
        val formats = info.formats.orEmpty()
        val duration = info.duration
        val heights = formats.map { it.height }.filter { it > 0 }.distinct().sortedDescending()
        val list = mutableListOf<QualityPreset>()
        val added = mutableSetOf<Int>()

        if (heights.isNotEmpty()) {
            val maxH = heights.first()
            val bestSize = estimateVideoSize(formats, maxH, duration)
            val sub = when {
                maxH >= 2160 -> "4K Ultra HD · MP4"
                maxH >= 1080 -> "Full HD · MP4"
                maxH >= 720 -> "HD · MP4"
                else -> "Standard · MP4"
            }
            list.add(
                QualityPreset(
                    id = "best",
                    label = "Best (${maxH}p)",
                    subtitle = sub,
                    sizeText = if (bestSize > 0) "~${formatBytes(bestSize)}" else "",
                    isAudio = false,
                    maxHeight = null,
                )
            )
            added.add(maxH)

            for (target in listOf(1080, 720, 480, 360)) {
                if (list.size >= 3) break
                val match = heights.firstOrNull { it <= target }
                if (match != null && match !in added && match < maxH) {
                    val est = estimateVideoSize(formats, match, duration)
                    val tag = when {
                        match <= 480 -> "Data saver"
                        match == 720 -> "Balanced"
                        else -> "Full HD"
                    }
                    list.add(
                        QualityPreset(
                            id = match.toString(),
                            label = "${match}p MP4",
                            subtitle = "$tag · Plays anywhere",
                            sizeText = if (est > 0) "~${formatBytes(est)}" else "",
                            isAudio = false,
                            maxHeight = match,
                        )
                    )
                    added.add(match)
                }
            }
        } else {
            list.add(
                QualityPreset(
                    id = "best",
                    label = "Best quality",
                    subtitle = "MP4 video",
                    sizeText = "",
                    isAudio = false,
                    maxHeight = null,
                )
            )
        }

        val approxAudio = if (duration > 0) ((160.0 * 1000.0 / 8.0) * duration).toLong() else 0L
        list.add(
            QualityPreset(
                id = "audio_mp3",
                label = "Audio MP3",
                subtitle = "192 kbps · Audio only",
                sizeText = if (approxAudio > 0) "~${formatBytes(approxAudio)}" else "",
                isAudio = true,
                maxHeight = null,
            )
        )
        return list
    }

    private fun renderPresets(presets: List<QualityPreset>) {
        currentPresets = presets
        binding.presetList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        selectedPreset = presets.firstOrNull()

        presets.forEachIndexed { index, preset ->
            val itemBinding = ItemPresetBinding.inflate(inflater, binding.presetList, false)
            itemBinding.presetLabel.text = preset.label
            itemBinding.presetSubtitle.text = preset.subtitle
            itemBinding.presetSize.text = preset.sizeText
            itemBinding.presetSize.visibility = if (preset.sizeText.isNotBlank()) View.VISIBLE else View.GONE
            itemBinding.presetRoot.setBackgroundResource(
                if (index == 0) R.drawable.bg_preset_selected else R.drawable.bg_preset
            )
            itemBinding.presetRoot.tag = preset.id

            itemBinding.presetRoot.setOnClickListener {
                if (isDownloading) return@setOnClickListener
                selectedPreset = preset
                for (i in 0 until binding.presetList.childCount) {
                    val child = binding.presetList.getChildAt(i)
                    child.setBackgroundResource(
                        if (child.tag == preset.id) R.drawable.bg_preset_selected else R.drawable.bg_preset
                    )
                }
                binding.readyPanel.visibility = View.GONE
                binding.progressPanel.visibility = View.GONE
                updateDownloadBtnLabel()
            }
            binding.presetList.addView(itemBinding.root)
        }
        updateDownloadBtnLabel()
    }

    private fun updateDownloadBtnLabel() {
        val p = selectedPreset
        binding.downloadBtn.text = when {
            p == null -> "Download Video"
            p.isAudio -> "Download ${p.label}"
            else -> "Download ${p.label.removeSuffix(" MP4")}"
        }
    }

    private fun fetchInfo(rawInput: String, isRetryAfterUpdate: Boolean = false) {
        if (isFetching || isDownloading) return
        val extracted = extractFirstUrl(rawInput)
        val normalized = if (!extracted.startsWith("http://", true) && !extracted.startsWith("https://", true) && extracted.contains(".")) {
            "https://$extracted"
        } else {
            extracted
        }

        if (!isValidWebUrl(normalized)) {
            showError("Please paste a valid public video link from YouTube, Facebook, Instagram, TikTok, or another site.")
            return
        }

        hideError()
        binding.urlInput.setText(normalized)
        binding.urlInput.setSelection(normalized.length)
        currentUrl = normalized
        isFetching = true
        binding.fetchBtn.isEnabled = false
        binding.resultCard.visibility = View.GONE
        binding.loadingCard.visibility = View.VISIBLE
        binding.loadingText.text = if (isRetryAfterUpdate) "Retrying with updated engine…" else "Fetching video details…"

        val app = application as ClipFetchApp
        lifecycleScope.launch {
            try {
                if (!app.engineReady.isCompleted) {
                    binding.loadingText.text = "Setting up engine (first run only)…"
                }
                app.engineReady.await().getOrThrow()

                val info = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().getInfo(buildBaseRequest(normalized))
                }
                currentInfo = info

                binding.platformTag.text = (detectPlatform(info.webpageUrl ?: normalized) ?: "VIDEO").uppercase(Locale.ROOT)
                binding.videoTitle.text = info.title?.takeIf { it.isNotBlank() } ?: "Untitled video"
                val author = info.uploader?.takeIf { it.isNotBlank() } ?: ""
                binding.videoAuthor.text = author
                binding.videoAuthor.visibility = if (author.isNotBlank()) View.VISIBLE else View.GONE

                val dur = formatDuration(info.duration)
                binding.videoDuration.text = dur
                binding.videoDuration.visibility = if (dur.isNotBlank()) View.VISIBLE else View.GONE

                if (!info.thumbnail.isNullOrBlank()) {
                    binding.videoThumb.load(info.thumbnail) {
                        crossfade(true)
                    }
                } else {
                    binding.videoThumb.setImageDrawable(null)
                }

                renderPresets(buildPresets(info))
                binding.progressPanel.visibility = View.GONE
                binding.readyPanel.visibility = View.GONE
                binding.loadingCard.visibility = View.GONE
                binding.resultCard.visibility = View.VISIBLE
            } catch (t: Throwable) {
                if (!isRetryAfterUpdate && shouldRetryWithEngineUpdate(t)) {
                    binding.loadingText.text = "Updating engine & retrying…"
                    val updated = runCatching { app.updateEngineIfNeeded(force = true) }.isSuccess
                    if (updated) {
                        isFetching = false
                        binding.fetchBtn.isEnabled = true
                        fetchInfo(normalized, isRetryAfterUpdate = true)
                        return@launch
                    }
                }
                binding.loadingCard.visibility = View.GONE
                showError(humanizeError(t))
            } finally {
                isFetching = false
                binding.fetchBtn.isEnabled = true
            }
        }
    }

    private fun startDownload(isRetryAfterUpdate: Boolean = false) {
        val info = currentInfo ?: return
        val preset = selectedPreset ?: return
        if (isDownloading) return

        hideError()
        isDownloading = true
        binding.downloadBtn.isEnabled = false
        binding.downloadBtn.text = "Downloading…"
        binding.readyPanel.visibility = View.GONE
        binding.progressPanel.visibility = View.VISIBLE
        binding.progressStatus.text = if (isRetryAfterUpdate) "Retrying with updated engine…" else "Connecting…"
        binding.progressPct.text = "0%"
        binding.progressBar.progress = 0
        binding.progressStats.text = ""

        val url = info.webpageUrl?.takeIf { it.isNotBlank() } ?: currentUrl
        val jobDir = File(cacheDir, "dl_${UUID.randomUUID().toString().replace("-", "")}").apply { mkdirs() }

        lifecycleScope.launch {
            try {
                val app = application as ClipFetchApp
                app.engineReady.await().getOrThrow()

                val saved = withContext(Dispatchers.IO) {
                    val request = buildBaseRequest(url)
                    request.addOption("-o", File(jobDir, "%(title).80B.%(ext)s").absolutePath)

                    if (preset.isAudio) {
                        request.addOption("-f", "bestaudio/best")
                        request.addOption("-x")
                        request.addOption("--audio-format", "mp3")
                        request.addOption("--audio-quality", "192K")
                    } else {
                        val h = preset.maxHeight
                        val fmt = if (h != null) {
                            "bv*[height<=$h][ext=mp4][vcodec^=avc1]+ba[ext=m4a]/bv*[height<=$h][ext=mp4]+ba[ext=m4a]/b[height<=$h][ext=mp4]/bv*[height<=$h]+ba/b[height<=$h]/b"
                        } else {
                            "bv*[ext=mp4][vcodec^=avc1]+ba[ext=m4a]/bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b"
                        }
                        request.addOption("-f", fmt)
                        request.addOption("--merge-output-format", "mp4")
                    }

                    YoutubeDL.getInstance().execute(request) { progress, etaInSeconds, line ->
                        runOnUiThread {
                            if (progress >= 0f) {
                                val pct = progress.toInt().coerceIn(0, 100)
                                binding.progressBar.progress = pct
                                binding.progressPct.text = "$pct%"
                                binding.progressStatus.text = if (pct >= 99) "Saving to Gallery…" else "Downloading…"
                            }
                            val speedMatch = Regex("""at\s+([^\s]+/s)""").find(line)
                            val parts = mutableListOf<String>()
                            speedMatch?.groupValues?.get(1)?.let { parts.add(it) }
                            if (etaInSeconds > 0) parts.add("${etaInSeconds}s left")
                            binding.progressStats.text = parts.joinToString(" · ")
                        }
                    }

                    val outputFile = jobDir.listFiles()
                        ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                        ?.maxByOrNull { it.length() }
                        ?: throw IllegalStateException("Download completed, but no file was produced.")

                    val ext = outputFile.extension.ifBlank { if (preset.isAudio) "mp3" else "mp4" }
                    val friendly = MediaStoreSaver.sanitizeFileName(info.title ?: "clipfetch-video", ext)
                    MediaStoreSaver.saveToGallery(this@MainActivity, outputFile, friendly, preset.isAudio)
                }

                lastSavedMedia = saved
                binding.progressPanel.visibility = View.GONE
                binding.readyPanel.visibility = View.VISIBLE
                binding.readyTitle.text = if (preset.isAudio) "Saved to Music!" else "Saved to Gallery!"
                binding.readyMeta.text = "${formatBytes(saved.sizeBytes)} · ${saved.folderLabel}/${saved.displayName}"
                Toast.makeText(this@MainActivity, "Saved to ${saved.folderLabel}", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                jobDir.deleteRecursively()
                if (!isRetryAfterUpdate && shouldRetryWithEngineUpdate(t)) {
                    binding.progressStatus.text = "Updating engine…"
                    val updated = runCatching { (application as ClipFetchApp).updateEngineIfNeeded(force = true) }.isSuccess
                    if (updated) {
                        isDownloading = false
                        binding.downloadBtn.isEnabled = true
                        startDownload(isRetryAfterUpdate = true)
                        return@launch
                    }
                }
                binding.progressPanel.visibility = View.GONE
                showError(humanizeError(t))
            } finally {
                jobDir.deleteRecursively()
                isDownloading = false
                binding.downloadBtn.isEnabled = true
                updateDownloadBtnLabel()
            }
        }
    }

    private fun updateEngine() {
        val app = application as ClipFetchApp
        lifecycleScope.launch {
            try {
                val status = app.updateEngineIfNeeded(force = true)
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "Engine updated! Ready for the latest sites."
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Engine is already up to date."
                    else -> "Update check finished."
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            } catch (t: Throwable) {
                Toast.makeText(this@MainActivity, "Update failed: ${humanizeError(t)}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
