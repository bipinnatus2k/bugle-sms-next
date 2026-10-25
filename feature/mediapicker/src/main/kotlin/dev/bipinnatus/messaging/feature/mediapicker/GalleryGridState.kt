package dev.bipinnatus.messaging.feature.mediapicker

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 图库网格的增量分页状态 holder(S15 T15.2 状态上提)。
 *
 * items / loading / endReached 与网格滚动位原本以 `remember` 持在 [GalleryTabContent]
 * 的组合里:面板收起(COLLAPSED 时整块出组合)或页签切走即丢弃,重开重新全量查
 * MediaStore、滚动位归零。本类把这份状态的生命周期对齐到"会话"而非"组合"——
 * holder 经注入缝传入(与 [GalleryRepository]/[PermissionGate] 同型,测试自持一份
 * 保证隔离),缺省共用 [DefaultGalleryGridState]:进程级单例,页签来回切与面板
 * 收起重开都不丢;进程重启自然重查(与旧 remember 在进程死亡后的语义一致)。
 *
 * 在途页的协程也挂在本 holder 的 [scope] 上,不挂组合的 `rememberCoroutineScope`:
 * 页签切走/面板收起不再取消装载,`loading` 守卫不会卡死。
 *
 * 纯状态迁移(票面要求):行为面(items 追加序、去重入装载、空页 = 翻尽、
 * SecurityException 吞掉)与旧实现一字不差,只是宿主从组合换到 holder。
 */
class GalleryGridState(
    /** 装载协程域(与组合生命期解耦;缺省主线程 immediate,状态写回恒在主线程)。 */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    /** 已装载条目(新→旧序由 [GalleryRepository] 保证;增量追加)。 */
    var items: List<GalleryItem> by mutableStateOf(emptyList())
        internal set

    /** 后端翻尽(装载到空页)。 */
    var endReached: Boolean by mutableStateOf(false)
        internal set

    /** 有一页在途(重入装载守卫)。 */
    var loading: Boolean by mutableStateOf(false)
        internal set

    /** 网格滚动位(页签来回切、面板收起重开都保留)。 */
    val listState: LazyGridState = LazyGridState()

    /** 权限纪元:上次装载所见的 mediaGranted;翻转即复位(旧 `remember(mediaGranted)` 复位语义)。 */
    internal var permissionEpoch: Boolean? = null

    /**
     * 装载代次:[reset] 时自增,在途页的续体按代次丢弃——复位(权限纪元翻转)后,
     * 复位前发出的那一页不得写进新纪元的空列表(生产:revoke→regrant 的在途页;
     * 测试:Robolectric 池化 sandbox 下共享 holder 跨用例的在途页)。
     */
    private var generation: Int = 0

    /** 复位分页状态与权限纪元(纪元翻转时调用;复位后重进组合会重新记录纪元并重新首载)。 */
    internal fun reset() {
        generation++
        items = emptyList()
        endReached = false
        loading = false
        permissionEpoch = null
    }

    /**
     * 装载下一页(去重入;空页 = 翻尽)。IO 切换包住 [GalleryRepository] 调用,
     * 状态写回在 [scope] 的主线程上(与旧实现同线程纪律);写回前校验代次,
     * 已被 [reset] 作废的在途页整页丢弃。
     */
    fun loadMore(repository: GalleryRepository, pageSize: Int) {
        if (loading || endReached) return
        loading = true
        val offset = items.size
        val gen = generation
        scope.launch {
            val page: List<GalleryItem>
            try {
                page = try {
                    withContext(Dispatchers.IO) { repository.loadPage(offset, pageSize) }
                } catch (ignored: SecurityException) {
                    emptyList()
                }
            } finally {
                // 复审修复:任何异常路径都要放下 loading——holder 是进程级单例,旧
                // remember 版靠组合销毁自愈,这里不自愈,楔死 = 图库永久空转。代次
                // 守卫避免清掉 reset 之后新一代装载的旗标。
                if (gen == generation) {
                    loading = false
                }
            }
            if (gen != generation) return@launch
            if (page.isEmpty()) {
                endReached = true
            } else {
                items = items + page
            }
        }
    }
}

/**
 * 会话级共享 holder(注入缝的缺省值)。面板收起即整体出组合,holder 必须在组合之外
 * 存活——顶层实例的生命期 = 进程 = "会话内"的实用近似;不落 prefs,与页签记忆同语义。
 */
internal val DefaultGalleryGridState: GalleryGridState = GalleryGridState()
