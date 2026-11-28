package br.com.temporizar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import br.com.temporizar.app.SessionController
import br.com.temporizar.app.data.Session
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.TimeEngine
import kotlinx.coroutines.delay

val LocalController = staticCompositionLocalOf<SessionController> { error("SessionController não fornecido") }

/** Avisos do app: aparecem no topo da tela, para não cobrir os botões de ação. */
val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("SnackbarHostState não fornecido") }

/** Barra do topo das telas. */
@Composable
fun AppTopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                }
            }
        },
        actions = actions
    )
}

/** Ponto de estado: verde rodando, amarelo pausado. */
@Composable
fun StatusDot(color: Color, size: Dp = 12.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

/**
 * Instante atual para desenhar o visor. Muda só na virada do minuto mostrado (nunca a cada
 * segundo) e na hora em que a tela volta a aparecer. Quando a regressiva chega a zero, pede ao
 * controlador que registre o fim (o alarme também faz isso; o registro é idempotente).
 */
@Composable
fun rememberDisplayClock(controller: SessionController, session: Session?): Clock {
    var now by remember { mutableStateOf(controller.now()) }
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    LaunchedEffect(session, resumes) {
        while (true) {
            val current = controller.now()
            now = current
            val run = session?.toRun() ?: break
            if (TimeEngine.isExpired(run, current)) {
                controller.checkExpiry()
                break
            }
            val wait = TimeEngine.msUntilDisplayChange(run, current) ?: break
            delay(wait + 50)
        }
    }
    return now
}
