package br.com.temporizar.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import br.com.temporizar.app.TemporizarApp
import kotlinx.coroutines.launch

private const val HOME = "inicio"
private const val NOTE = "nota/{id}"
private const val SESSION = "sessao/{id}"
private const val HISTORY = "historico"
private const val PERMISSIONS = "permissoes?primeira={primeira}"
private const val PROJECTS = "projetos"
private const val DATA = "dados"

/** Navegação entre as telas. Quando uma sessão termina, a tela de nota abre sozinha. */
@Composable
fun AppRoot(onStarted: (Long) -> Unit) {
    val nav = rememberNavController()
    val controller = LocalController.current
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    val rootScope = rememberCoroutineScope()
    val engine by controller.engine.collectAsStateWithLifecycle()
    val newRequests by (context.applicationContext as TemporizarApp).newSessionRequests.collectAsStateWithLifecycle()

    // Primeira abertura: mostra as permissões uma única vez, mesmo que a tela seja recriada
    // (girar, tema, teclado) antes de tocar em Continuar.
    var firstRunShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val onPermissions = nav.currentBackStackEntry?.destination?.route == PERMISSIONS
        if (!firstRunShown && !onPermissions && !prefs.getBoolean(PREF_PERMISSIONS_SEEN, false)) {
            firstRunShown = true
            nav.navigate("permissoes?primeira=true")
        }
    }

    // Fim do tempo (zerou ou Finalizar): abre "O que foi feito nesse período?" (uma de cada vez,
    // se várias sessões terminarem juntas).
    val nextNote = engine.noteReady.firstOrNull()?.id
    LaunchedEffect(nextNote) {
        if (nextNote != null) openNote(nav, nextNote)
    }

    // "+ Novo" na pílula: volta ao Início, onde fica o formulário do próximo.
    LaunchedEffect(newRequests) {
        if (newRequests > 0 && nextNote == null) nav.popBackStack(HOME, inclusive = false)
    }

    Box(Modifier.fillMaxSize()) {
        NavHost(navController = nav, startDestination = HOME) {
            composable(HOME) {
                HomeScreen(
                    onHistory = { nav.navigate(HISTORY) { launchSingleTop = true } },
                    onPermissions = { nav.navigate("permissoes?primeira=false") { launchSingleTop = true } },
                    onProjects = { nav.navigate(PROJECTS) { launchSingleTop = true } },
                    onData = { nav.navigate(DATA) { launchSingleTop = true } },
                    onStarted = onStarted
                )
            }
            composable(
                PERMISSIONS,
                arguments = listOf(navArgument("primeira") { type = NavType.BoolType; defaultValue = false })
            ) { entry ->
                PermissionsScreen(
                    firstRun = entry.arguments?.getBoolean("primeira") ?: false,
                    onDone = { if (!nav.popBackStack()) nav.navigate(HOME) }
                )
            }
            composable(NOTE, arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                val id = entry.arguments?.getLong("id") ?: 0L
                SessionScreen(
                    id = id,
                    afterFinish = true,
                    onClose = { if (!nav.popBackStack(HOME, inclusive = false)) nav.navigate(HOME) },
                    onDeleted = {}
                )
            }
            composable(PROJECTS) {
                ProjectsScreen(onBack = { nav.popBackStack() })
            }
            composable(DATA) {
                DataScreen(onBack = { nav.popBackStack() })
            }
            composable(HISTORY) {
                HistoryScreen(
                    onBack = { nav.popBackStack() },
                    onOpen = { id -> nav.navigate("sessao/$id") { launchSingleTop = true } }
                )
            }
            composable(SESSION, arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                val id = entry.arguments?.getLong("id") ?: 0L
                SessionScreen(
                    id = id,
                    afterFinish = false,
                    onClose = { nav.popBackStack() },
                    onDeleted = { deleted ->
                        nav.popBackStack()
                        rootScope.launch {
                            val result = snackbar.showSnackbar(
                                "Sessão excluída",
                                actionLabel = "Desfazer",
                                duration = SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) controller.restore(deleted)
                        }
                    }
                )
            }
        }
        // Avisos no topo, para não cobrir os botões de ação.
        SnackbarHost(
            snackbar,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 8.dp, end = 8.dp)
        )
    }
}

private fun openNote(nav: NavHostController, id: Long) {
    val entry = nav.currentBackStackEntry
    val already = entry?.destination?.route == NOTE && entry.arguments?.getLong("id") == id
    if (already) return
    nav.navigate("nota/$id") {
        popUpTo(HOME) { inclusive = false }
        launchSingleTop = true
    }
}
