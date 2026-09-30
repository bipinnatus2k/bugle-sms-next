package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.TextUtils
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.SecureRandom

/**
 * 平台 MMS 传输的 PDU 临时文件通道(phase-4 Z1)。镜像 legacy
 * com.android.messaging.datamodel.MmsFileProvider + FileProvider 的契约(两者均在
 * :app 源集,:core:mms-protocol 不可依赖,src 树零改动红线禁止搬移,故按契约移植):
 *  - 文件落 `context.cacheDir/rawmms/<id>.dat`(MmsFileProvider.getDirectory/getFile,
 *    MmsFileProvider.java:61-83);
 *  - uri 形如 `content://<authority>/<随机正整数>`(FileProvider.buildFileUri,
 *    FileProvider.java:85-94;无扩展名参数——MmsFileProvider.getFile 的 path+".dat" 约定);
 *  - fileId 只认数字(FileProvider.isValidFileId,:51-60),openFile 按 fileMode 开
 *    r / w+truncate(FileProvider.openFile,:112-123),路径穿越经 canonicalPath 校验
 *    (MmsFileProvider.getFile,:66-72);
 *  - 清单声明 exported=false + grantUriPermissions=true(与 MmsFileProvider 在
 *    AndroidManifest.xml:300-304 的声明一致,authority 改为
 *    `<applicationId>.core.mmsprotocol.rawmms`,见模块 AndroidManifest.xml)。
 */
class RawMmsProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val fileId = uri.path ?: return null
        if (!isValidFileId(fileId)) {
            return null
        }
        val file = fileFor(context!!, fileId) ?: return null
        val pfdMode =
            if (TextUtils.equals(mode, "r")) {
                ParcelFileDescriptor.MODE_READ_ONLY
            } else {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            }
        return ParcelFileDescriptor.open(file, pfdMode)
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        val fileId = uri.path ?: return 0
        if (!isValidFileId(fileId)) {
            return 0
        }
        val file = fileFor(context!!, fileId) ?: return 0
        return if (file.delete()) 1 else 0
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null // Don't support queries.(FileProvider.java:130-134)

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        null // Don't support inserts.(FileProvider.java:137-140)

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0 // Don't support updates.(FileProvider.java:142-147)

    override fun getType(uri: Uri): String? =
        null // No need for mime types.(FileProvider.java:150-153)

    companion object {
        private val RANDOM_ID = SecureRandom() // FileProvider.java:40(Random 的安全替身,仅取正长整数)

        private const val RAW_MMS_DIR: String = "rawmms" // MmsFileProvider.java:36
        const val FILE_EXTENSION: String = ".dat" // MmsFileProvider.getFile 的 path+".dat"

        /** 运行期 authority(<applicationId>.core.mmsprotocol.rawmms;见模块清单注释)。 */
        fun authorityOf(appContext: Context): String =
            appContext.packageName + ".core.mmsprotocol.rawmms"

        /** FileProvider.isValidFileId(:51-60):首字符可带 "/",余者必须全数字。 */
        fun isValidFileId(fileId: String): Boolean {
            for (index in (if (fileId.startsWith("/")) 1 else 0) until fileId.length) {
                if (!fileId[index].isDigit()) {
                    return false
                }
            }
            return true
        }

        /** MmsFileProvider.getFile(:61-79):rawmms/<id>.dat,canonicalPath 防穿越。 */
        fun fileFor(appContext: Context, fileId: String): File? {
            val directory = File(appContext.cacheDir, RAW_MMS_DIR)
            val normalizedId = if (fileId.startsWith("/")) fileId.substring(1) else fileId
            val filePath = File(directory, normalizedId + FILE_EXTENSION)
            return try {
                if (!filePath.canonicalPath.startsWith(directory.canonicalPath)) {
                    android.util.Log.e(
                        "RawMmsProvider",
                        "getFile: path ${filePath.canonicalPath} does not start with " +
                            directory.canonicalPath,
                    )
                    return null
                }
                filePath
            } catch (e: IOException) {
                android.util.Log.e("RawMmsProvider", "getFile: getCanonicalPath failed ", e)
                null
            }
        }

        /** FileProvider.ensureFileExists(:67-77)。 */
        fun ensureFileExists(file: File): Boolean {
            return try {
                val parentDir = file.parentFile
                if (parentDir != null && (parentDir.exists() || parentDir.mkdirs())) {
                    file.createNewFile()
                } else {
                    false
                }
            } catch (e: IOException) {
                false
            }
        }

        /** FileProvider.buildFileUri(:85-94)的移植(无扩展名参数,同 MmsFileProvider.buildRawMmsUri)。 */
        fun buildRawMmsUri(appContext: Context): Uri {
            var fileId: Long
            do {
                fileId = RANDOM_ID.nextLong()
            } while (fileId == Long.MIN_VALUE)
            val positiveId = Math.abs(fileId)
            return Uri.Builder()
                .authority(authorityOf(appContext))
                .scheme(ContentResolver.SCHEME_CONTENT)
                .appendPath(positiveId.toString())
                .build()
        }
    }
}

/**
 * [PlatformMmsTransport] 的 PDU 文件读写面:uri 的创建/写入/读取/删除,全部走
 * RawMmsProvider 的 content uri(保证电话进程可读——与旧 MmsSender.writePduToTempFile
 * + MmsFileProvider.buildRawMmsUri 的通道同构,MmsSender.java:168-213 / 240-262)。
 */
class RawMmsPduStore(private val appContext: Context) {

    /** 新建空文件并返回其 content uri(MmsFileProvider.buildRawMmsUri,MmsFileProvider.java:43-50)。 */
    fun newPduUri(): Uri {
        val uri = RawMmsProvider.buildRawMmsUri(appContext)
        val file = fileFor(uri)
        if (file == null || !RawMmsProvider.ensureFileExists(file)) {
            android.util.Log.e(TAG, "Failed to create temp file ${file?.absolutePath}")
        }
        return uri
    }

    /** 写 PDU 字节(MmsSender.writePduToTempFile 的 writer.write 段,MmsSender.java:187)。 */
    fun writePdu(uri: Uri, pdu: ByteArray): Boolean {
        return try {
            appContext.contentResolver.openOutputStream(uri)?.use { it.write(pdu) } != null
        } catch (e: IOException) {
            android.util.Log.e(TAG, "Cannot write temporary file $uri", e)
            false
        }
    }

    /** 读响应 PDU(SendStatusReceiver 回执后 ProcessSentMessageAction 从 uri 取回的通道)。 */
    fun readPdu(uri: Uri): ByteArray? {
        return try {
            appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: IOException) {
            android.util.Log.e(TAG, "Cannot read temporary file $uri", e)
            null
        }
    }

    /** 清理(MmsSender.java:189-190 的 tempFile.delete() 语义,收尾统一化)。 */
    fun deletePdu(uri: Uri) {
        try {
            fileFor(uri)?.delete()
        } catch (e: Exception) {
            android.util.Log.w(TAG, "deletePdu failed for $uri", e)
        }
    }

    private fun fileFor(uri: Uri): File? {
        val path = uri.path ?: return null
        return RawMmsProvider.fileFor(appContext, path)
    }

    companion object {
        private const val TAG: String = "RawMmsPduStore"
    }
}
