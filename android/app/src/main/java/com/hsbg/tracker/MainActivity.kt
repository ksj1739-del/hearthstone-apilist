package com.hsbg.tracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.hsbg.tracker.ui.codex.CardDetailScreen
import com.hsbg.tracker.ui.codex.CodexScreen
import com.hsbg.tracker.ui.entry.MatchEntrySheet
import com.hsbg.tracker.ui.home.HomeScreen
import com.hsbg.tracker.ui.home.RegisterScreen
import com.hsbg.tracker.ui.leaderboard.LeaderboardScreen
import com.hsbg.tracker.ui.meta.CompDetailScreen
import com.hsbg.tracker.ui.meta.HeroDetailScreen
import com.hsbg.tracker.ui.meta.MetaScreen
import com.hsbg.tracker.ui.player.PlayerScreen
import com.hsbg.tracker.ui.settings.SettingsScreen
import com.hsbg.tracker.ui.theme.Hs
import com.hsbg.tracker.ui.theme.HsTheme
import com.hsbg.tracker.work.Notifier

/** 화면 경로. 인자는 URL 인코딩해서 넘긴다. */
object Routes {
    const val HOME = "home"
    const val LEADERBOARD = "leaderboard"
    const val META = "meta"
    const val CODEX = "codex"
    const val SETTINGS = "settings"
    const val REGISTER = "register"

    /** 추적 중인 사람(나·즐겨찾기) 또는 리더보드의 아무나. */
    fun player(id: String) = "player?id=${Uri.encode(id)}"
    fun lbPlayer(board: String, name: String) = "player?board=${Uri.encode(board)}&name=${Uri.encode(name)}"
    fun hero(cardId: String) = "hero/${Uri.encode(cardId)}"
    fun comp(id: String) = "comp/${Uri.encode(id)}"
    fun card(dbfId: Int) = "card/$dbfId"
    fun match(id: Long) = "match/$id"
}

/** 알림에서 열 판 기록 (영웅·등수 입력 시트). -1 이면 새 기록을 직접 추가. null 이면 닫힘. */
object PendingEntry {
    val matchId = mutableStateOf<Long?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent {
            HsTheme {
                // 휴대폰 글자 크기를 크게 해 두면 이름·숫자가 줄바꿈되며 칸이 늘어난다. 앱 안에서는 기본 크기까지만 따른다.
                val d = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale.coerceAtMost(1.0f)),
                ) { AppRoot() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val id = intent?.getLongExtra(Notifier.EXTRA_MATCH_ID, 0L) ?: 0L
        if (id != 0L) PendingEntry.matchId.value = id
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.HOME, "내 기록", Icons.Filled.Home),
    Tab(Routes.LEADERBOARD, "순위", Icons.Filled.Leaderboard),
    Tab(Routes.META, "메타", Icons.Filled.Insights),
    Tab(Routes.CODEX, "도감", Icons.Filled.MenuBook),
    Tab(Routes.SETTINGS, "설정", Icons.Filled.Settings),
)

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val pending by PendingEntry.matchId
    Scaffold(
        containerColor = Hs.Bg,
        bottomBar = {
            if (TABS.any { it.route == current }) {
                NavigationBar(containerColor = Hs.Surface) {
                    TABS.forEach { t ->
                        NavigationBarItem(
                            selected = current == t.route,
                            onClick = { nav.goTab(t.route) },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Hs.Gold, selectedTextColor = Hs.Gold, indicatorColor = Hs.Surface2,
                                unselectedIconColor = Hs.Muted, unselectedTextColor = Hs.Muted,
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = Routes.HOME, modifier = Modifier.padding(pad)) {
            composable(Routes.HOME) { HomeScreen(nav) }
            composable(Routes.REGISTER) { RegisterScreen(nav) }
            composable(Routes.LEADERBOARD) { LeaderboardScreen(nav) }
            composable(Routes.META) { MetaScreen(nav) }
            composable(Routes.CODEX) { CodexScreen(nav) }
            composable(Routes.SETTINGS) { SettingsScreen(nav) }
            composable(
                "player?id={id}&board={board}&name={name}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("board") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { e ->
                val a = e.arguments
                PlayerScreen(nav, a?.getString("id"), a?.getString("board"), a?.getString("name"))
            }
            composable("hero/{cardId}") { e -> HeroDetailScreen(nav, e.arguments?.getString("cardId").orEmpty()) }
            composable("comp/{id}") { e -> CompDetailScreen(nav, e.arguments?.getString("id").orEmpty()) }
            composable("card/{id}", arguments = listOf(navArgument("id") { type = NavType.IntType })) { e ->
                CardDetailScreen(nav, e.arguments?.getInt("id") ?: 0)
            }
            composable("match/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                com.hsbg.tracker.ui.match.MatchDetailScreen(nav, e.arguments?.getLong("id") ?: 0L)
            }
        }
    }
    pending?.let { id -> MatchEntrySheet(matchId = id.takeIf { it > 0 }, onDismiss = { PendingEntry.matchId.value = null }) }
}

fun NavHostController.goTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}
