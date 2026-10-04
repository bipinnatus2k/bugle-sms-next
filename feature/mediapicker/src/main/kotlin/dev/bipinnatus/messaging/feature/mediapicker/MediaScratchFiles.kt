package dev.bipinnatus.messaging.feature.mediapicker

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * scratch 产物落点(MediaScratchFileProvider 等价物,MP3/MP4 共用)。
 *
 * legacy 体系 = 自研 ContentProvider(content://…MediaScratchFileProvider/<随机数字 id>,
 * 目录 context.cacheDir/mediascratchspace,MediaScratchFileProvider.java:48-75)。现代面
 * 改用 androidx FileProvider:
 *  - 同一物理目录 cacheDir/mediascratchspace(与 legacy 产物同处);
 *  - authority 固定 "dev.bipinnatus.messaging.mediapicker.scratch"(清单注册,
 *    grantUriPermissions=true 供 TakePicture/CaptureVideo 系统相机契约授写);
 *  - 文件**预创建**(旧 ensureFileExists 同语义,FileProvider.java:66-76):系统相机 /
 *    FileProvider.openFile 都要求文件已存在。
 *
 * 附件链消费 content uri(legacy 发送管线 ContentResolver.openInputStream 同源);
 * 差异(uri 形状 content://…scratch/mediascratchspace/<名>.<ext> vs 旧数字 id)已在
 * 票据登记。
 */
object MediaScratchFiles {

    /** 与 :feature:mediapicker 清单 provider 的 authorities 逐字一致。 */
    const val AUTHORITY: String = "dev.bipinnatus.messaging.mediapicker.scratch"

    /** 旧 MEDIA_SCRATCH_SPACE_DIR(MediaScratchFileProvider.java:50)。 */
    const val SCRATCH_DIR: String = "mediascratchspace"

    /** 一次产出的双面:物理文件(相机/录音器直写)+ 附件链 uri(content://)。 */
    data class ScratchOutput(val file: File, val uri: String)

    /**
     * 预登记一个 scratch 产物:随机文件名 + 扩展名,目录不存在则建(旧
     * ensureFileExists 的 mkdirs 分支),空文件先落地。
     *
     * uri 手工构造(与 androidx FileProvider SimplePathStrategy.getUriForFile 对根下
     * 文件的产出逐字一致:content://AUTHORITY/<cache-path name>/<文件名>;openFile 按
     * 首段 tag 查根再拼相对路径,同一路径成立)。不走 getUriForFile 的原因:其根匹配
     * 用 getCanonicalPath() 前缀比较,Windows 测试环境(repo 统一 -Djava.io.tmpdir
     * 前斜杠重定向)下 canonical 化为反斜杠而根保持正斜杠,前缀判定必败;真机无此
     * 差异,手工构造两侧语义相同。
     */
    fun create(context: Context, extension: String): ScratchOutput {
        val dir = File(context.cacheDir, SCRATCH_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val name = String.format(Locale.US, "scratch_%016x.%s", System.nanoTime(), extension)
        val file = File(dir, name)
        if (!file.exists()) {
            file.createNewFile()
        }
        val uri = android.net.Uri.Builder()
            .scheme(android.content.ContentResolver.SCHEME_CONTENT)
            .authority(AUTHORITY)
            .appendEncodedPath("$SCRATCH_DIR/$name")
            .build()
            .toString()
        return ScratchOutput(file, uri)
    }

    /** 删除产物(录音重录/过短丢弃;legacy 走 ContentResolver.delete,同效)。 */
    fun delete(output: ScratchOutput) {
        output.file.delete()
    }
}
