package app.openpad

import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.openpad.health.Health
import app.openpad.service.StopTile
import app.openpad.health.HealthSync
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.openpad.data.BackupException
import app.openpad.data.MAX_BACKUP_BYTES
import app.openpad.ui.ConnectScreen
import app.openpad.ui.HistoryScreen
import app.openpad.ui.OpenPadTheme
import app.openpad.ui.PadButton
import app.openpad.ui.RestoreDialog
import app.openpad.ui.SettingsActions
import app.openpad.ui.SettingsScreen
import app.openpad.ui.WalkActions
import app.openpad.ui.WalkScreen
import app.openpad.ui.palFor
import app.openpad.ui.palOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Log lines shown in Settings; Copy and Save… get the whole log. */
private const val LOG_LINES = 100

class MainActivity : ComponentActivity() {
    private val controller get() = (application as OpenPadApp).controller
    private var afterGrant: (() -> Unit)? = null

    private val btPerms = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val then = afterGrant; afterGrant = null
        if (hasBt()) ensureOn(then) else controller.toast("OpenPad needs the Nearby devices permission to talk to the treadmill.")
    }
    private val askEnable = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val then = afterGrant; afterGrant = null
        if (controller.tm.bluetoothOn) then?.invoke()
    }

    // Health Connect: the choice waiting on its permission dialog, and what was already granted.
    private var pendingHealth: HealthSync? = null
    private var pendingHave: Set<String> = emptySet()
    private val askHealth = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val want = pendingHealth ?: return@registerForActivityResult
        pendingHealth = null
        controller.setHealthSync(want, pendingHave + granted)
    }

    private fun chooseHealth(want: HealthSync) {
        if (want == HealthSync.OFF) return controller.setHealthSync(HealthSync.OFF, emptySet())
        if (!controller.health.available) return controller.toast("Health Connect isn't available on this phone")
        lifecycleScope.launch {
            val have = runCatching { controller.health.granted() }.getOrDefault(emptySet())
            val need = Health.permissionsFor(want)
            if (have.containsAll(need)) controller.setHealthSync(want, have)
            else { pendingHealth = want; pendingHave = have; askHealth.launch(need) }
        }
    }

    /** Android's own "add this tile?" dialog. */
    private fun addStopTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, StopTile::class.java), "Stop belt", Icon.createWithResource(this, R.drawable.ic_stop), mainExecutor,
        ) { r ->
            when (r) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> controller.toast("Added to Quick Settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> controller.toast("Already in Quick Settings")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit // the user said no
                else -> controller.toast("Couldn't add it. Edit Quick Settings and drag in Stop belt.")
            }
        }
    }

    private fun hasBt() = btPerms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Make sure we have permission and Bluetooth is on, then run [then]. */
    private fun withBluetooth(then: () -> Unit) {
        val need = (btPerms + Manifest.permission.POST_NOTIFICATIONS).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) return ensureOn(then)
        afterGrant = then
        askPerms.launch(need.toTypedArray())
    }

    private fun ensureOn(then: (() -> Unit)?) {
        if (controller.tm.bluetoothOn) { then?.invoke(); return }
        afterGrant = then
        askEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        autoConnect = savedInstanceState == null
        // Edge-to-edge and the window colour are set before the first frame, so it's laid
        // out once with the right insets and there's no flash of the wrong background.
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        systemBars(palOf(controller.prefs.theme, night).bg.toArgb())
        setContent { Root() }
        // Today's steps from Health Connect: refreshed while OpenPad is on screen
        // (Android only allows foreground reads), every 5 minutes.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) { controller.refreshHealthSteps(); delay(5 * 60_000L) }
            }
        }
    }

    private var autoConnect = false

    private var barsBg: Int? = null

    /** Bars and window in the theme's background colour (again only when the theme changes). */
    private fun systemBars(bg: Int) {
        if (bg == barsBg) return
        barsBg = bg
        enableEdgeToEdge(SystemBarStyle.dark(bg), SystemBarStyle.dark(bg))
        window.setBackgroundDrawable(ColorDrawable(bg))
    }

    override fun onStart() {
        super.onStart()
        // Reconnect to the last treadmill straight away when we already can.
        // Done in onStart (visible) so Android allows the foreground service.
        if (autoConnect && hasBt() && controller.tm.bluetoothOn) controller.connectLast()
        autoConnect = false
    }

    override fun onStop() {
        super.onStop()
        controller.scanner.stop()
        controller.log.flush()
    }

    /** A picked file as text. Stops at [MAX_BACKUP_BYTES], so a video picked by mistake can't fill the memory. */
    private fun readText(uri: Uri): String {
        val bytes = contentResolver.openInputStream(uri)!!.use { it.readNBytes(MAX_BACKUP_BYTES + 1) }
        if (bytes.size > MAX_BACKUP_BYTES) throw BackupException("That file is too big to be an OpenPad backup.")
        return String(bytes)
    }

    private enum class Page { HISTORY, SETTINGS }

    @Composable
    private fun Root() {
        val c = controller
        val ui by c.ui.collectAsStateWithLifecycle()
        val pal = palFor(ui.theme)
        val scope = rememberCoroutineScope()
        var page by rememberSaveable { mutableStateOf<Page?>(null) }
        var toast by remember { mutableStateOf<String?>(null) }
        val view = LocalView.current

        // Already done in onCreate; this only follows a theme change made in Settings.
        SideEffect { systemBars(pal.bg.toArgb()) }
        LaunchedEffect(Unit) { c.toasts.collect { toast = it; delay(2600); toast = null } }
        // Keep the screen awake for the whole walk.
        DisposableEffect(ui.sessionActive || ui.running) {
            view.keepScreenOn = ui.sessionActive || ui.running
            onDispose { view.keepScreenOn = false }
        }
        // Mid-walk the walk screen stays over the lock screen, so STOP needs no unlock.
        // Only that screen: History and Settings still ask for the unlock.
        val overLock = page == null && (ui.running || ui.alarm != null || (ui.sessionActive && !ui.held))
        LaunchedEffect(overLock) { setShowWhenLocked(overLock) }
        BackHandler(page != null) { page = null }

        val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            scope.launch {
                runCatching { contentResolver.openOutputStream(uri)?.use { it.write(c.csv().toByteArray()) } }
                    .onSuccess { c.toast("Exported") }.onFailure { c.toast("Export failed") }
            }
        }
        val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            runCatching { contentResolver.openOutputStream(uri)?.use { it.write(c.log.text().toByteArray()) } }
                .onSuccess { c.toast("Log saved") }.onFailure { c.toast("Couldn't save") }
        }

        val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            c.scope.launch {
                runCatching {
                    val bytes = c.backup().toByteArray()
                    // "wt": picking an older, longer backup must not leave its end behind.
                    withContext(Dispatchers.IO) { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
                }.onSuccess { c.toast("Backup saved") }.onFailure { c.toast("Backup failed: nothing usable was saved") }
            }
        }
        val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            c.scope.launch { c.previewRestore { readText(uri) } }
        }
        // Any file type: phones disagree on what a .csv is, and OpenPad checks the file itself.
        val restore = { pickBackup.launch(arrayOf("*/*")) }

        // Made once: a new holder on every recomposition (each BLE packet) would redraw the walk screen.
        val walkActions = remember {
            WalkActions(
                main = c::mainButton,
                nudge = c::nudge,
                setTarget = { c.setTarget(it) },
                preset = c::preset,
                savePreset = c::savePreset,
                defaultPreset = c::resetPreset,
                history = { page = Page.HISTORY },
                settings = { page = Page.SETTINGS },
                setLayout = c::setWalkLayout,
                saveNow = c::saveNow,
                hold = c::holdWalk,
                startPlan = c::startPlan,
                startGoal = c::startGoal,
                endPlan = { c.endPlan("button") },
                cancel = c::disconnect,
            )
        }

        OpenPadTheme(pal) {
            Box(Modifier.fillMaxSize().background(pal.bg).safeDrawingPadding()) {
                when (page) {
                    Page.HISTORY -> {
                        val sessions by c.history.collectAsStateWithLifecycle()
                        LaunchedEffect(Unit) { c.loadHistory() }
                        HistoryScreen(sessions, ui.unit, onBack = { page = null }, onDelete = c::deleteSession,
                            onExport = { saveCsv.launch("openpad-${LocalDate.now()}.csv") }, onRestore = restore)
                    }
                    Page.SETTINGS -> {
                        // The latest lines only, rebuilt (off the main thread) when the log has changed.
                        val first = remember { c.log.version to c.log.tail(LOG_LINES) }
                        var logText by remember { mutableStateOf(first.second) }
                        LaunchedEffect(Unit) {
                            var seen = first.first
                            while (true) {
                                delay(2000)
                                val v = c.log.version
                                if (v != seen) { seen = v; logText = withContext(Dispatchers.Default) { c.log.tail(LOG_LINES) } }
                            }
                        }
                        // Made once: a new holder on every recomposition would redraw the whole screen.
                        val actions = remember {
                            SettingsActions(
                                back = { page = null },
                                unit = c::setUnit,
                                theme = c::setTheme,
                                stepGoal = c::setStepGoal,
                                backup = { saveBackup.launch("openpad-backup-${LocalDate.now()}.txt") },
                                restore = restore,
                                fineRemote = c::setFineRemote,
                                addStopTile = ::addStopTile,
                                copyLog = {
                                    getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("OpenPad log", c.log.text()))
                                    c.toast("Log copied")
                                },
                                saveLog = { saveLog.launch("openpad-log.txt") },
                                clearLog = { c.log.clear(); logText = "" },
                                listen = c::setListenPrivate,
                                readErrorCode = c::readErrorCode,
                                readAutoMode = c::readAutoMode,
                                health = ::chooseHealth,
                                syncHealth = c::syncAllWalks,
                                disconnect = c::disconnect,
                                forget = c::forgetDevice,
                            )
                        }
                        SettingsScreen(ui, logText, BuildConfig.VERSION_NAME, actions)
                    }
                    null -> if (ui.wanted || ui.connected) {
                        WalkScreen(ui, walkActions)
                    } else {
                        val scanning by c.scanner.scanning.collectAsStateWithLifecycle()
                        val found by c.scanner.found.collectAsStateWithLifecycle()
                        val timedOut by c.scanner.timedOut.collectAsStateWithLifecycle()
                        DisposableEffect(Unit) { onDispose { c.scanner.stop() } }
                        ConnectScreen(ui, scanning, timedOut, found,
                            onConnectLast = { withBluetooth { c.connectLast() } },
                            onScan = { withBluetooth { c.scanner.start() } },
                            onStopScan = { c.scanner.stop() },
                            onPick = c::connect,
                            onDemo = c::startDemo,
                            onHistory = { page = Page.HISTORY },
                            onSettings = { page = Page.SETTINGS },
                            onFinishHeld = c::saveNow)
                    }
                }

                toast?.let {
                    Text(it, color = pal.bg, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 110.dp, start = 24.dp, end = 24.dp)
                            .clip(RoundedCornerShape(50)).background(pal.text).padding(horizontal = 16.dp, vertical = 10.dp))
                }
            }
            val found by c.restore.collectAsStateWithLifecycle()
            found?.let { RestoreDialog(it, ui.healthSync != HealthSync.OFF, c::confirmRestore, c::cancelRestore) }
            ui.alarm?.let { a -> AlarmOverlay(a, c::dismissAlarm) }
        }
    }

    @Composable
    private fun AlarmOverlay(a: Alarm, dismiss: () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFFB3261E)).clickable(enabled = false) {}.safeDrawingPadding().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(a.title, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(a.text, color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center)
            if (a.reconnecting) Text("Reconnecting…", color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp)
            PadButton("Dismiss", dismiss, Modifier.padding(top = 24.dp), bg = Color.White, fg = Color.Black, height = 56.dp)
        }
    }
}

