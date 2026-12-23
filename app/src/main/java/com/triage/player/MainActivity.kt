package com.triage.player

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

class MainActivity : ComponentActivity() {

    private val incomingSharedUrl = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        extractSharedText(intent)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TriagePlayerScreen(
                    sharedUrl = incomingSharedUrl.value,
                    onConsumedSharedUrl = { incomingSharedUrl.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedText(intent)
    }

    private fun extractSharedText(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                incomingSharedUrl.value = text
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun TriagePlayerScreen(
    sharedUrl: String?,
    onConsumedSharedUrl: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Shared 512MB SimpleCache + OkHttp upstream used by all panes
    val sharedCacheResources = remember {
        val cacheDir = File(context.cacheDir, "media3_shared_triage")
        val evictor = LeastRecentlyUsedCacheEvictor(512L * 1024L * 1024L)
        val dbProvider = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(cacheDir, evictor, dbProvider)
        val upstreamFactory = OkHttpDataSource.Factory(OkHttpClient())
        val cacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        Pair(cache, cacheFactory)
    }

    val controllers = remember {
        List(3) { index ->
            PanePlayerController(
                context = context,
                paneIndex = index,
                sharedCacheDataSourceFactory = sharedCacheResources.second
            )
        }
    }

    var paneCount by remember { mutableIntStateOf(2) } // Toggle between 2 or 3 visible panes
    var activePaneIndex by remember { mutableIntStateOf(0) }
    var soloAudioMode by remember { mutableStateOf(true) } // Pause other panes when switching focus

    // Clean up players and cache when Activity finishes
    DisposableEffect(Unit) {
        onDispose {
            controllers.forEach { it.release() }
            runCatching { sharedCacheResources.first.release() }
        }
    }

    // Poll playback & buffer telemetry every 250ms
    LaunchedEffect(paneCount) {
        while (true) {
            for (i in 0 until paneCount) {
                controllers[i].pollProgress()
            }
            delay(250L)
        }
    }

    fun selectPane(index: Int) {
        activePaneIndex = index
        if (soloAudioMode) {
            controllers.forEachIndexed { idx, ctrl ->
                if (idx != index) ctrl.pause()
            }
        }
    }

    fun loadIntoPane(index: Int, rawUrl: String) {
        scope.launch {
            val result = YouTubeStreamResolver.resolve(rawUrl, maxHeight = 720, preferAvc1 = true)
            result.onSuccess { resolved ->
                controllers[index].loadStream(
                    stream = resolved,
                    autoPlay = (index == activePaneIndex)
                )
            }
        }
    }

    // Route incoming Share-sheet links into the first empty pane (or active pane)
    LaunchedEffect(sharedUrl) {
        val url = sharedUrl ?: return@LaunchedEffect
        val targetIndex = (0 until paneCount).firstOrNull {
            controllers[it].state.value.stream == null
        } ?: activePaneIndex
        selectPane(targetIndex)
        loadIntoPane(targetIndex, url)
        onConsumedSharedUrl()
    }

    val activeController = controllers[activePaneIndex]
    val activeState by activeController.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Stacked 2 or 3 Video Panes
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (i in 0 until paneCount) {
                VideoPaneCard(
                    controller = controllers[i],
                    isActive = (i == activePaneIndex),
                    onSelectPane = { selectPane(i) },
                    onLoadUrl = { url -> loadIntoPane(i, url) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Shared Bottom Triage Transport & Step HUD
        Surface(
            color = Color(0xFF1C1C1E),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Pane count toggle (2P / 3P)
                FilledTonalButton(
                    onClick = {
                        paneCount = if (paneCount == 2) 3 else 2
                        if (activePaneIndex >= paneCount) activePaneIndex = 0
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("${paneCount}P", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }

                // Step -5s / -0.5s
                OutlinedButton(
                    onClick = { activeController.seekBy(-5_000L) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("-5s", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { activeController.seekBy(-500L) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("-0.5s", fontSize = 12.sp)
                }

                // Active Pane Play/Pause
                Button(
                    onClick = { activeController.togglePlayPause() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF3B30)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (activeState.isPlaying) "PAUSE" else "PLAY",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                // Step +0.5s / +5s
                OutlinedButton(
                    onClick = { activeController.seekBy(500L) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("+0.5s", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { activeController.seekBy(5_000L) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("+5s", fontSize = 12.sp)
                }
            }
        }
    }
}
