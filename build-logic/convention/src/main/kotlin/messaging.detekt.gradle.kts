// messaging.detekt — 静态分析约定薄壳:唯一职责是把 DevDetektSetup(单一实现源)
// 应用到本项目。全部 Android 模块已经由 messaging.android.library / messaging.android
// .application 间接获得,不要再在此重复应用;:core:domain 这类非 Android 模块按 id
// 应用本插件。
import dev.bipinnatus.messaging.buildlogic.setupDevDetekt

setupDevDetekt()
