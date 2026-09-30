package dev.bipinnatus.messaging.core.common

import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

/**
 * 协程调度器抽象:domain 层(用例、状态机)只依赖本接口来隔离协程调度,
 * 不直接引用 [Dispatchers],使领域代码保持纯 JVM、可注入测试调度器。
 */
interface AppDispatchers {
    val main: CoroutineContext
    val io: CoroutineContext
    val default: CoroutineContext
}

/**
 * 生产默认实现,直接映射 kotlinx.coroutines 的标准调度器。
 */
object DefaultAppDispatchers : AppDispatchers {
    override val main: CoroutineContext = Dispatchers.Main
    override val io: CoroutineContext = Dispatchers.IO
    override val default: CoroutineContext = Dispatchers.Default
}
