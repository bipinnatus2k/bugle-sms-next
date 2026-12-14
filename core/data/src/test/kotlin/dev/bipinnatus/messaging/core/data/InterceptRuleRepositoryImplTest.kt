package dev.bipinnatus.messaging.core.data

import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * u10 后置收尾:[InterceptRuleRepositoryImpl] 发件人规则写路径归一化(格式变体
 * 落同一个 UNIQUE 键)+ 双形态删除(收尾前的原始串行仍可删)。
 */
class InterceptRuleRepositoryImplTest {

    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.CHINA)
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun setSenderRule_storesNormalizedKey() = runTest {
        val dao = RecordingInterceptRuleDao()

        InterceptRuleRepositoryImpl(dao).setSenderRule("13800138000", allow = true)

        val row = dao.inserted.single()
        assertEquals("+8613800138000", row.destination)
        assertTrue(row.allow)
    }

    @Test
    fun removeSenderRule_deletesRawAndNormalizedForms() = runTest {
        val dao = RecordingInterceptRuleDao()

        InterceptRuleRepositoryImpl(dao).removeSenderRule("13800138000")

        assertEquals(listOf("13800138000", "+8613800138000"), dao.deleted)
    }

    @Test
    fun removeSenderRule_singleDeleteWhenAlreadyCanonical() = runTest {
        val dao = RecordingInterceptRuleDao()

        InterceptRuleRepositoryImpl(dao).removeSenderRule("+8613800138000")

        assertEquals(listOf("+8613800138000"), dao.deleted)
    }

    // ---- u14:豁免词写面直达 DAO ------------------------------------------------

    @Test
    fun addAndRemoveExemptRule_delegateToDao() = runTest {
        val dao = RecordingInterceptRuleDao()
        val repo = InterceptRuleRepositoryImpl(dao)

        val id = repo.addExemptRule("还款提醒", isRegex = false)
        repo.removeExemptRule(id)

        assertEquals("还款提醒", dao.insertedExempts.single().pattern)
        assertEquals(listOf(id), dao.deletedExempts)
    }
}
