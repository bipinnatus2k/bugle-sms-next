package dev.bipinnatus.messaging.core.chatui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 兜底分支判定契约(规格 ② 9.3,覆盖 5.3 的判定表)。
 *
 * 纯 JVM:镂空首字母在 Compose 面既不可被 TalkBack 朗读、也不可被文本断言命中,
 * 所以"哪条兜底分支被选中"这件事只能在纯函数这一层测;度量归 ChatAvatarSizeTest。
 */
class InitialsRuleTest {

    @Test
    fun `null name has no initial`() {
        assertNull(initialsOf(null))
    }

    @Test
    fun `empty name has no initial`() {
        assertNull(initialsOf(""))
    }

    @Test
    fun `blank name has no initial`() {
        assertNull(initialsOf("   "))
    }

    @Test
    fun `bare phone number uses the person glyph`() {
        assertNull(initialsOf("13900003000"))
    }

    @Test
    fun `grouped international number uses the person glyph`() {
        assertNull(initialsOf("+86 139 6000 3000"))
    }

    /** 规格 ② D6 的 trim 收紧:旧实现这里返回 "1"。 */
    @Test
    fun `phone number with surrounding spaces uses the person glyph`() {
        assertNull(initialsOf(" 13900003000 "))
    }

    @Test
    fun `lowercase display name yields uppercase initial`() {
        assertEquals("A", initialsOf("ada lovelace"))
    }

    @Test
    fun `single word display name yields uppercase initial`() {
        assertEquals("A", initialsOf("Ada"))
    }

    @Test
    fun `cjk name yields its first character`() {
        assertEquals("李", initialsOf("李雷"))
    }

    @Test
    fun `number with a space after the plus sign uses the person glyph`() {
        assertNull(initialsOf("+ 13900003000"))
    }
}
