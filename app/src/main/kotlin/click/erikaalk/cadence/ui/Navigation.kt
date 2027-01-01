package click.erikaalk.cadence.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import click.erikaalk.cadence.designsystem.CadenceMotion
import click.erikaalk.cadence.data.SyncOutcome
import click.erikaalk.cadence.designsystem.LocalReducedMotion
import click.erikaalk.cadence.ui.manual.ManualCourseDraft
import click.erikaalk.coloroskit.components.CoSnackBarState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 二级页，从设置页或课表页顶栏点进去。只有“应用授权”里还有一层：单个应用的权限，由那一页自己用 [SubPageLayer] 盖上去。 */
sealed interface SubPage {
    /** 计划：之前没做完的、今天和以后的。从课表页顶栏进。 */
    data object Plan : SubPage

    /** 一个教务来源的登录与同步。 */
    class Source(val sourceId: String) : SubPage {
        internal var loginRevision by mutableStateOf(0)
            private set
        internal var result by mutableStateOf<SyncOutcome?>(null)
        private var lastSuccess: java.time.Instant? = null

        internal fun observeSuccess(time: java.time.Instant?) {
            if (time != lastSuccess && result is SyncOutcome.Failed) result = null
            lastSuccess = time
        }

        internal var diagnostic by mutableStateOf<Diagnostic?>(null)
            private set

        internal fun loginSucceeded() {
            loginRevision++
            result = null
            dismissDiagnostic()
        }

        internal suspend fun sync(request: suspend (String) -> SyncOutcome) {
            val revision = loginRevision
            result = null
            val outcome = request(sourceId)
            if (revision == loginRevision) result = outcome
        }

        internal class Diagnostic(scope: CoroutineScope, read: suspend ((String) -> Unit) -> String) {
            var text by mutableStateOf("正在等待诊断…")
                private set
            val job = scope.launch { text = read { text = it } }
        }

        internal fun startDiagnostic(scope: CoroutineScope, read: suspend ((String) -> Unit) -> String) {
            if (diagnostic == null) diagnostic = Diagnostic(scope, read)
        }

        internal fun dismissDiagnostic() {
            diagnostic?.job?.cancel()
            diagnostic = null
        }
    }
    data class CardTransactions(val sourceId: String) : SubPage
    data object Reminders : SubPage
    data object AppAccess : SubPage
    data object Couple : SubPage
    class ManualCourse : SubPage {
        internal var draft: ManualCourseDraft? = null
    }
    data object HiddenCourses : SubPage
}

/**
 * 整个 App 共用一条 Snackbar（设计库 `CoSnackBarHost`，在根布局最上层，浮在悬浮底栏之上）。
 * 做成 CompositionLocal 而不是一路传参：每一页、每个面板都要报「已 X」「X 失败」，
 * 而它们谁也不关心 Snackbar 放在哪。
 *
 * [show] **不挂起**，显示用的是根布局的作用域：
 * - 调用方要是在自己的协程里等 `CoSnackBarState.show` 走完（2.8 秒），这段时间里页面关不掉、按钮还能再点一次；
 * - 页面离开时它的作用域被取消，而库的 `show` 被取消时不收回提示，那条 Snackbar 就一直挂在屏幕上。
 */
class SnackBar(private val state: CoSnackBarState, private val scope: CoroutineScope) {
    private var current: Job? = null

    /**
     * 新的顶掉旧的，不排队：库的 `show` 是排队的，连点十次同一个失败入口就要播将近半分钟，切页之后还在播。
     * 取消正在显示的那条不会把提示挂住——下一条马上重新设置并在结束时收回。
     */
    fun show(text: String) {
        current?.cancel()
        current = scope.launch { state.show(text) }
    }
}

val LocalSnackBar = staticCompositionLocalOf<SnackBar> { error("LocalSnackBar 没有在根布局提供") }

/**
 * 二级页的进出（COUI 的 Activity 转场，设计库 spec 07 §7）：新页从右侧整屏推入 350ms，
 * 返回时向右整屏退出。开了「减少动态」只剩淡入淡出。
 *
 * 退场动画还在播的时候 [page] 已经是 null 了，所以留住最后一个非空值给它画完，
 * 否则「返回」会先闪一下空白再滑走。
 * ponytail: 旧页让位（左移 30%、压暗到半透明）没做，底下那页原地不动；要做就把底层接上同一个进度。
 */
@Composable
fun <T : Any> SubPageLayer(page: T?, content: @Composable (T) -> Unit) {
    val reduced = LocalReducedMotion.current
    var last by remember { mutableStateOf(page) }
    if (page != null) last = page
    AnimatedVisibility(
        visible = page != null,
        enter = if (reduced) {
            fadeIn(tween(CadenceMotion.PAGE))
        } else {
            slideInHorizontally(tween(CadenceMotion.PAGE, easing = CadenceMotion.PageEnter)) { it }
        },
        exit = if (reduced) {
            fadeOut(tween(CadenceMotion.PAGE))
        } else {
            slideOutHorizontally(tween(CadenceMotion.PAGE, easing = CadenceMotion.PageExit)) { it }
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // 挡住底下那一页：命中测试停在最上层有 pointerInput 的兄弟节点，这里只要占住位置就够了，不能 consume。
                // 以前把每个事件都 consume 掉，列表的拖动检测在越过 touch slop 之前看到事件被父级消费，就当成别人抢走了，
                // 真手指起手那几个小位移全被判掉，长列表经常划不动（adb input swipe 一步就越过 slop，所以复现不了）
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                },
        ) {
            last?.let { content(it) }
        }
    }
}
