package app.glasstile.launcher

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract.Instances
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executors

class CalendarEvent(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean)

class Music(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val controller: MediaController?)

/** Data for the calendar, weather, music and photo tiles. Each source works only while its tile is pinned. */
class LiveTiles(private val context: Context, private val prefs: Prefs) {
    var onChange: () -> Unit = {}

    var events: List<CalendarEvent> = emptyList()
    var weather: Weather? = prefs.weather
    var music: Music? = null
    var photo: Bitmap? = null
        private set
    var lastPhoto: Bitmap? = null
        private set
    var photoSince = 0L
        private set

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var running = false
    private var kinds: Set<String> = emptySet()
    private var weatherTried = 0L
    private var photoIndex = -1

    // ---- Lifecycle ----------------------------------------------------------------------------

    fun start(tiles: List<Tile>) {
        running = true
        setTiles(tiles)
    }

    fun stop() {
        running = false
        stopMusic()
    }

    fun destroy() {
        stop()
        onChange = {}
        worker.shutdown()
    }

    /** Call whenever the layout changes. */
    fun setTiles(tiles: List<Tile>) {
        kinds = tiles.map { it.key }.toSet()
        if (!running) return
        if (Tile.MUSIC in kinds) startMusic() else stopMusic()
        if (Tile.PHOTOS in kinds && photo == null) nextPhoto()
        tick()
    }

    /** Called about once a minute while Start is visible. */
    fun tick() {
        if (!running) return
        if (Tile.CALENDAR in kinds) loadEvents()
        if (Tile.WEATHER in kinds) loadWeather()
    }

    private fun work(job: () -> Unit) {
        if (!worker.isShutdown) worker.execute { runCatching(job) }
    }

    private fun publish(change: () -> Unit) = main.post {
        change()
        onChange()
    }

    // ---- Calendar -----------------------------------------------------------------------------

    val canReadCalendar
        get() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun loadEvents() {
        if (!canReadCalendar) return
        work {
            val now = System.currentTimeMillis()
            val uri = Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now - DAY)
                ContentUris.appendId(it, now + 14 * DAY)
            }.build()
            val found = ArrayList<CalendarEvent>()
            context.contentResolver.query(
                uri,
                arrayOf(Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY),
                "${Instances.VISIBLE} = 1", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val allDay = c.getInt(4) == 1
                    fun time(column: Int) = c.getLong(column).let { if (allDay) utcDayToLocal(it, ZoneId.systemDefault()) else it }
                    found += CalendarEvent(c.getLong(0), c.getString(1).orEmpty(), time(2), time(3), allDay)
                }
            }
            val next = found.filter { it.end > now }.sortedBy { it.begin }.take(12)
            publish { events = next }
        }
    }

    // ---- Weather ------------------------------------------------------------------------------

    private fun loadWeather(force: Boolean = false) {
        val city = prefs.city ?: return
        val now = System.currentTimeMillis()
        val fresh = weather?.let { now - it.at in 0 until 45 * MINUTE } == true
        val waited = SystemClock.elapsedRealtime() - weatherTried
        if (!force && (fresh || (weatherTried != 0L && waited < 5 * MINUTE))) return
        weatherTried = SystemClock.elapsedRealtime()
        work {
            val w = WeatherApi.fetch(city)
            main.post {
                if (prefs.city == city) {
                    prefs.weather = w
                    weather = w
                    onChange()
                }
            }
        }
    }

    fun setCity(city: City) {
        prefs.city = city
        prefs.weather = null
        weather = null
        onChange()
        loadWeather(force = true)
    }

    /** [done] gets null when the search failed, e.g. without a connection. */
    fun searchCity(name: String, done: (List<City>?) -> Unit) {
        if (worker.isShutdown) return
        worker.execute {
            val r = runCatching { WeatherApi.search(name) }.getOrNull()
            main.post { done(r) }
        }
    }

    // ---- Photos -------------------------------------------------------------------------------

    private val photoDir get() = File(context.filesDir, "photos")

    fun nextPhoto() {
        if (Tile.PHOTOS !in kinds) return
        work {
            val files = photoDir.listFiles().orEmpty().filter { it.extension == "jpg" }.sorted()
            if (files.isEmpty() || (files.size == 1 && photo != null)) return@work
            photoIndex = (photoIndex + 1) % files.size
            val bmp = BitmapFactory.decodeFile(files[photoIndex].path) ?: return@work
            publish { showPhoto(bmp) }
        }
    }

    fun showPhoto(bmp: Bitmap) {
        lastPhoto = photo
        photo = bmp
        photoSince = SystemClock.uptimeMillis()
    }

    /** Copies the pictures, scaled down, so that no storage permission is needed later. */
    fun importPhotos(uris: List<Uri>, done: (Int) -> Unit) {
        if (worker.isShutdown) return
        worker.execute {
            val fresh = File(context.filesDir, "photos.new")
            fresh.deleteRecursively()
            fresh.mkdirs()
            var n = 0
            for (uri in uris.take(MAX_PHOTOS)) {
                val ok = runCatching {
                    val bmp = Backdrop.decode(context, uri, 1200)
                    File(fresh, "%03d.jpg".format(n)).outputStream().use {
                        check(bmp.compress(Bitmap.CompressFormat.JPEG, 88, it))
                    }
                }.isSuccess
                if (ok) n++
            }
            if (n > 0) {
                photoDir.deleteRecursively()
                fresh.renameTo(photoDir)
                photoIndex = -1
            }
            main.post {
                if (n > 0) {
                    photo = null
                    nextPhoto()
                }
                done(n)
            }
        }
    }

    // ---- Music --------------------------------------------------------------------------------

    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, NotificationTiles::class.java)
    private var controllers: List<MediaController> = emptyList()
    private var watching = false
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { useControllers(it.orEmpty()) }
    private val controllerChanged = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = readMusic()
        override fun onMetadataChanged(metadata: MediaMetadata?) = readMusic()
        override fun onSessionDestroyed() = readMusic()
    }

    /** Android ties this to notification access. */
    private fun startMusic() {
        if (watching) return
        runCatching {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, listener, main)
            watching = true
            useControllers(sessions.getActiveSessions(listener))
        }
    }

    private fun stopMusic() {
        if (!watching) return
        watching = false
        sessions.removeOnActiveSessionsChangedListener(sessionsChanged)
        controllers.forEach { it.unregisterCallback(controllerChanged) }
        controllers = emptyList()
    }

    private fun useControllers(list: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(controllerChanged) }
        controllers = list
        list.forEach { it.registerCallback(controllerChanged, main) }
        readMusic()
    }

    private fun readMusic() {
        fun playing(c: MediaController) =
            c.playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

        val c = controllers.firstOrNull(::playing) ?: controllers.firstOrNull { it.metadata != null }
        val m = c?.metadata
        music = if (c == null || m == null) null else Music(
            (m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: m.getString(MediaMetadata.METADATA_KEY_TITLE)).orEmpty(),
            (m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)).orEmpty(),
            m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            playing(c), c,
        )
        onChange()
    }

    companion object {
        const val MAX_PHOTOS = 30
        private const val MINUTE = 60_000L
        private const val DAY = 24 * 60 * MINUTE

        /** All-day events are stored as UTC midnights; this gives midnight of the same date here. */
        fun utcDayToLocal(ms: Long, zone: ZoneId): Long =
            Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
