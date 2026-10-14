package click.erikaalk.cadence.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 用户在 App 里改课表（显示名、颜色、备注、隐藏、本地覆盖、手动课程、学期、导入）的统一出口：
 * 先写库，再走后处理链（不变量 10）。只写库的话，小组件、正在显示的上课提醒和流体云
 * 会停在旧课名、旧教室上，要等下一次同步或下一次闹钟才变。
 *
 * - 两步都在传进来的 App 级作用域里跑。面板、对话框、二级页一关，底栏一切页，页面自己的作用域就取消了，
 *   在那里写的话，库改了、后处理链却可能没跑。
 * - 一次一个，按调用的顺序来：连点几种颜色，留下的是最后点的那个；每次的后处理链都排在这次写库之后、
 *   下一次写库之前，最后一次重排提醒读到的一定是最后的课表。
 * - 写库出错照常抛出，不在这里接。
 */
class ScheduleEdits(
    private val scope: CoroutineScope,
    private val postCommit: SchedulePostCommit,
) {
    private val lock = Mutex()

    /**
     * 排一次改动，立即返回。要等写库和后处理链都跑完再往下走的页面 join 返回的 [Job]。
     *
     * 不经派发当场开始跑（[CoroutineStart.UNDISPATCHED]），在调用方的线程上就排进锁的队列，
     * 先点的一定先排上；锁是公平的，按排队顺序放行。
     */
    fun commit(write: suspend () -> Unit): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        lock.withLock {
            write()
            postCommit.onScheduleChanged()
        }
    }
}
