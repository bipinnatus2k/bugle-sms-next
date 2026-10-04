package dev.bipinnatus.messaging.feature.mediapicker

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * 权限门(组合级注入缝;legacy 各 chooser 的 requestPermissionLauncher +
 * missing_permission_view 语义,CameraMediaChooser.java:87-90/:162-170)。
 *
 * 多权限批量请求(RequestMultiplePermissions):图库在 API 33+ 需要同时持有
 * READ_MEDIA_IMAGES + READ_MEDIA_VIDEO。结果经 [overrides] 覆盖系统检查值(驱动
 * recomposition)。
 */
@Stable
class PermissionGate(
    /** 系统权限检查(注入缝;测试直接喂假值)。 */
    private val check: (String) -> Boolean,
) {
    /** 授权结果覆盖(启动请求后由回调写入;空 = 未见结果,走系统检查)。 */
    internal val overrides = mutableStateMapOf<String, Boolean>()

    /** 在途请求的权限(回调配对用)。 */
    internal var pendingRequest: List<String>? = null

    /** 平台启动器(rememberPermissionGate 装配;测试可置 null 直接吞掉请求)。 */
    internal var requestLauncher: ((List<String>) -> Unit)? = null

    /** 单权限判定(系统检查 + 回调覆盖)。 */
    fun isGranted(permission: String): Boolean =
        overrides[permission] ?: check(permission)

    /** 多权限与判定(图库 33+ 双媒体权限)。 */
    fun areGranted(vararg permissions: String): Boolean = permissions.all { isGranted(it) }

    /** 发起请求(无平台装配时静默吞,测试态)。 */
    fun request(permissions: List<String>) {
        pendingRequest = permissions
        requestLauncher?.invoke(permissions)
    }

    /** 便利重载。 */
    fun request(permission: String) = request(listOf(permission))

    /** 结果回收(rememberPermissionGate 的契约回调)。 */
    fun onRequestResult(permissions: List<String>?, results: Map<String, Boolean>) {
        if (permissions == null) return
        for (permission in permissions) {
            overrides[permission] = results[permission] == true
        }
        pendingRequest = null
    }
}

/**
 * 平台权限门装配(组合内一次性注册请求契约;UI 请求走系统权限对话框,结果写入
 * [PermissionGate.overrides] 驱动缺失权限态的显隐)。
 */
@Composable
fun rememberPermissionGate(): PermissionGate {
    val context = LocalContext.current
    val gate = remember(context) {
        PermissionGate { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        gate.onRequestResult(gate.pendingRequest, results)
    }
    gate.requestLauncher = { permissions -> launcher.launch(permissions.toTypedArray()) }
    DisposableEffect(Unit) {
        onDispose { gate.requestLauncher = null }
    }
    return gate
}

/** 应用上下文便利(线程外创建 scratch/查询用)。 */
internal fun Context.appContext(): Context = applicationContext
