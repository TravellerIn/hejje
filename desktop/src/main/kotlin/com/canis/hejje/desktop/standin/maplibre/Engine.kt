/*
 * MapLibre's Android names over MapLibre Native itself, so that the phone's map code draws the desktop's maps too:
 * the same style, the same light, land and hills.
 */
package org.maplibre.android

import android.content.Context
import com.canis.hejje.desktop.Desk
import org.maplibre.nativeffi.GpuDeviceHandle
import org.maplibre.nativeffi.GpuDeviceOptions
import org.maplibre.nativeffi.NetworkMode
import org.maplibre.nativeffi.RenderBackend
import org.maplibre.nativeffi.ResourceErrorReason
import org.maplibre.nativeffi.ResourceProvider
import org.maplibre.nativeffi.ResourceProviderCallback
import org.maplibre.nativeffi.ResourceResponse
import org.maplibre.nativeffi.ResourceResponseStatus
import org.maplibre.nativeffi.ResourceRoute
import org.maplibre.nativeffi.RuntimeEventHandler
import org.maplibre.nativeffi.RuntimeHandle
import org.maplibre.nativeffi.RuntimeOptions
import org.maplibre.nativeffi.setNetworkMode
import java.io.File
import java.net.URLDecoder

enum class WellKnownTileServer { MapLibre }
class RenderingEngine { enum class Type { VULKAN, OPENGL } }

/** The engine, one for all maps. Whoever needs it first starts it; without a graphics chip it throws, and maps are drawn plainly. */
object MapLibre {
    /** Whether map pictures may be fetched; what was fetched before is shown either way. */
    @Volatile var online = true
        set(value) { field = value; if (started != null) mode() }

    internal const val OWN = "hejje://"
    /** A picture of one clear point, until a source has its own. */
    internal const val NOTHING = OWN + "nothing"
    private val EMPTY = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg==")

    private var started: Result<Pair<RuntimeHandle, GpuDeviceHandle>>? = null
    internal val runtime get() = start().first
    internal val gpu get() = start().second

    fun getInstance(context: Context, key: String?, server: WellKnownTileServer, engine: RenderingEngine.Type) { start() }

    private fun mode() = setNetworkMode(if (online) NetworkMode.AUTOMATIC else NetworkMode.OFFLINE)

    @Synchronized private fun start(): Pair<RuntimeHandle, GpuDeviceHandle> = (started ?: runCatching {
        check(System.getProperty("hejje.map") != "off") { "Maps are drawn plainly" }
        val gpu = runCatching { GpuDeviceHandle.create() }.getOrElse { GpuDeviceHandle.create(GpuDeviceOptions(backend = RenderBackend.OPEN_GL)) }
        val dir = File(Desk.cache(), "map").apply { mkdirs() }
        val runtime = RuntimeHandle.create(RuntimeOptions(cachePath = File(dir, "tiles.db").path, userAgent = "HejjeDesktop/1.0"))
        // The names' letters come with the app.
        runtime.setResourceProvider(ResourceProvider(listOf(ResourceRoute(urlPrefix = OWN)), ResourceProviderCallback { request, handle ->
            val bytes = if (request.requestedUrl == NOTHING) EMPTY else MapLibre::class.java.getResourceAsStream("/" + URLDecoder.decode(request.requestedUrl.removePrefix(OWN), "UTF-8"))?.use { it.readBytes() }
            // The map may be gone by now, and nobody waits for the answer.
            runCatching { handle.use { it.complete(if (bytes != null) ResourceResponse(bytes = bytes) else ResourceResponse(ResourceResponseStatus.ERROR, ResourceErrorReason.NOT_FOUND)) } }
        }))
        if (System.getProperty("hejje.map") == "log") runtime.setEventHandler(RuntimeEventHandler { l -> l.forEach { if (it.message.isNotEmpty()) System.err.println("map: ${it.type} ${it.message}") } })
        mode()
        runtime to gpu
    }.also { started = it; it.exceptionOrNull()?.let { e -> System.err.println("No map engine here: ${e.message}") } }).getOrThrow()
}
