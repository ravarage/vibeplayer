package com.vibeplayer.playback

import android.content.Context
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.FileSettingsDao
import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.data.db.FolderSettingsDao
import com.vibeplayer.data.media.normalizeMediaPath
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.net.SignIns
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.VideoFormat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What has to be known about a video before it is opened. */
data class OpenFacts(
    /** What its history is kept under. */
    val key: String,
    val file: FileSettings?,
    val folderKey: String,
    val folder: FolderSettings?,
    /** The folder's settings as a show: the same folder may be opened as /sdcard/... or /storage/emulated/0/... */
    val showKey: String,
    val show: FolderSettings?,
    val settings: AppSettings,
    val clip: ClipInfo,
    /** Vulkan works for this format on this phone, as far as is known. */
    val vulkan: Boolean,
    /** The list to check the server's certificate with, when it has to be. */
    val certificates: String?
)

/** Reads the [OpenFacts] side by side, none of them on the main thread: loadfile follows with everything at once (P7-02). */
class OpenFactsReader(
    private val context: Context,
    private val files: FileSettingsDao,
    private val folders: FolderSettingsDao,
    private val settings: Flow<AppSettings>,
    /** Can create a temporary mpv handle. */
    private val gpuApis: () -> List<String>
) {
    /** @param probe look into the file for its format; over the network that would download its start once more, and mpv finds it itself. */
    suspend fun read(video: OpenRequest, probe: Boolean): OpenFacts = coroutineScope {
        val identity = video.identityKey ?: video.path
        val folderKey = video.folderKey?.let(SignIns::without) ?: File(SignIns.without(video.path)).parent.orEmpty()
        val showKey = normalizeMediaPath(folderKey)
        val key = async(Dispatchers.IO) { historyKey(identity) }
        val file = async(Dispatchers.IO) { stored(key.await(), video.path) }
        val folder = async(Dispatchers.IO) { folder(folderKey) }
        val show = async(Dispatchers.IO) { if (showKey == folderKey) null else folder(showKey) }
        val appSettings = async(Dispatchers.IO) { settings.first() }
        val clip = async(Dispatchers.IO) {
            if (probe) VideoFormatDetector.detectClip(context, video.path, video.identityKey) else ClipInfo(VideoFormat.OTHER)
        }
        val certificates = async(Dispatchers.IO) {
            if (NetOptions.needsCertificateCheck(video.path, video.netHints)) CertificateList.file(context) else null
        }
        val device = async(Dispatchers.IO) { DeviceProfiler.ensure(context) }
        // The driver cache reads SharedPreferences and looks at the Vulkan driver's file.
        val vulkan = async(Dispatchers.IO) {
            val libMpvHasVulkan = gpuApis().any { it.equals("vulkan", ignoreCase = true) }
            VulkanDriverCache.isVulkanAvailable(context, clip.await().format, libMpvHasVulkan) && !PlayerEngine.sessionVulkanFailed
        }
        device.await()
        OpenFacts(
            key.await(), file.await(), folderKey, folder.await(), showKey, show.await() ?: folder.await(),
            appSettings.await(), clip.await(), vulkan.await(), certificates.await()
        )
    }

    private suspend fun folder(key: String) = if (key.isEmpty()) null else folders.getByPath(key)

    /** Also under the keys of older versions: the bare path, and /sdcard. */
    private suspend fun stored(key: String, path: String): FileSettings? =
        listOf(key, path, key.replace(STORAGE, SDCARD), path.replace(STORAGE, SDCARD)).distinct().firstNotNullOfOrNull { files.getByKey(it) }

    companion object {
        private const val STORAGE = "/storage/emulated/0/"
        private const val SDCARD = "/sdcard/"

        /** IO only. Path and size, so another video under the same name starts from the beginning. */
        fun historyKey(path: String): String {
            val normalized = SignIns.without(normalizeMediaPath(path))
            val size = File(normalized).length().takeIf { it > 0L } ?: File(path).length() // 0: there is no such file
            return if (size > 0L) "$normalized:$size" else normalized
        }
    }
}
