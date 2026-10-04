/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.util

import com.google.common.base.CharMatcher

/**
 * Parsing the email address
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(CharMatcher 白名单/引号用户名校验循环/双点与
 * 首尾点规则逐行保留;user/host 可空与 Java 一致,toString 的 null 串接语义同位)。
 */
open class EmailAddress {
    protected var valid = false
    // @JvmField:user/host 与显式访问器 getUser/getHost/setHost 的 JVM 签名互斥,
    // 以字段直露消除平台声明冲突(Java 期字段语义同形)。
    @JvmField protected var user: String? = null
    @JvmField protected var host: String? = null
    protected var allowI18n = false

    /**
     * Parses the specified email address. Internationalized addresses are treated as invalid.
     *
     * @param emailString A string representing just an email address. It should
     * not contain any other tokens. `"Name&lt;foo@example.org>"` won't be valid.
     */
    constructor(emailString: String?) : this(emailString, false)

    /**
     * Parses the specified email address.
     *
     * @param emailString A string representing just an email address. It should
     * not contain any other tokens. `"Name&lt;foo@example.org>"` won't be valid.
     * @param i18n Accept an internationalized address if it is true.
     */
    constructor(emailString: String?, i18n: Boolean) {
        allowI18n = i18n
        valid = parseEmail(emailString)
    }

    /**
     * Parses the specified email address. Internationalized addresses are treated as invalid.
     *
     * @param user A string representing the username in the email prior to the '@' symbol
     * @param host A string representing the host following the '@' symbol
     */
    constructor(user: String, host: String) : this(user, host, false)

    /**
     * Parses the specified email address.
     *
     * @param user A string representing the username in the email prior to the '@' symbol
     * @param host A string representing the host following the '@' symbol
     * @param i18n Accept an internationalized address if it is true.
     */
    constructor(user: String, host: String, i18n: Boolean) {
        allowI18n = i18n
        this.user = user
        setHost(host)
    }

    protected fun parseEmail(emailString: String?): Boolean {
        // check for null
        if (emailString == null) {
            return false
        }

        // Check for an '@' character. Get the last one, in case the local part is
        // quoted. See http://b/1944742.
        val atIndex = emailString.lastIndexOf('@')
        if (atIndex <= 0 || // no '@' character in the email address
            // or @ on the first position
            atIndex == emailString.length - 1
        ) { // last character, no host
            return false
        }

        user = emailString.substring(0, atIndex)
        host = emailString.substring(atIndex + 1)

        return isValidInternal()
    }

    override fun toString(): String {
        return "$user@$host"
    }

    /**
     * Ensure the email address is valid, conforming to current RFC2821 and
     * RFC2822 guidelines (although some iffy characters, like ! and ;, are
     * allowed because they are not technically prohibited in the RFC)
     */
    private fun isValidInternal(): Boolean {
        val userLocal = user
        val hostLocal = host
        if (userLocal == null || hostLocal == null) {
            return false
        }

        if (userLocal.isEmpty() || hostLocal.isEmpty()) {
            return false
        }

        // check for white space in the host
        if (ANY_WHITESPACE.indexIn(hostLocal) >= 0) {
            return false
        }

        // ensure the host is above the minimum length
        if (hostLocal.length < 4) {
            return false
        }

        val firstDot = hostLocal.indexOf('.')

        // ensure host contains at least one dot
        if (firstDot == -1) {
            return false
        }

        // check if the host contains two continuous dots.
        if (hostLocal.contains("..")) {
            return false
        }

        // check if the first host char is a dot.
        if (hostLocal[0] == '.') {
            return false
        }

        val secondDot = hostLocal.indexOf(".", firstDot + 1)

        // if there's a dot at the end, there needs to be a second dot
        if (hostLocal[hostLocal.length - 1] == '.' && secondDot == -1) {
            return false
        }

        // Host must not have any disallowed characters; allowI18n dictates whether
        // host must be ASCII.
        if (!EMAIL_ALLOWED_CHARS.matchesAllOf(hostLocal) ||
            (!allowI18n && !CharMatcher.ascii().matchesAllOf(hostLocal))
        ) {
            return false
        }

        if (userLocal.startsWith(34.toChar().toString())) {
            if (!isQuotedUserValid()) {
                return false
            }
        } else {
            // check for white space in the user
            if (ANY_WHITESPACE.indexIn(userLocal) >= 0) {
                return false
            }

            // the user cannot contain two continuous dots
            if (userLocal.contains("..")) {
                return false
            }

            // User must not have any disallowed characters; allow I18n dictates whether
            // user must be ASCII.
            if (!EMAIL_ALLOWED_CHARS.matchesAllOf(userLocal) ||
                (!allowI18n && !CharMatcher.ascii().matchesAllOf(userLocal))
            ) {
                return false
            }
        }
        return true
    }

    private fun isQuotedUserValid(): Boolean {
        val userLocal = user
        if (userLocal == null) {
            return false
        }
        val limit = userLocal.length - 1
        if (limit < 1 || !userLocal.endsWith(34.toChar().toString())) {
            return false
        }

        // Unusual loop bounds (looking only at characters between the outer quotes,
        // not at either quote character). Plus, i is manipulated within the loop.
        var i = 1
        while (i < limit) {
            val ch = userLocal[i]
            if (ch == 34.toChar() || ch.code == 127 ||
                // No non-whitespace control chars:
                (ch.code < 32 && !ANY_WHITESPACE.matches(ch)) ||
                // No non-ASCII chars, unless i18n is in effect:
                (ch.code >= 128 && !allowI18n)
            ) {
                return false
            } else if (ch.code == 92) {
                if (i + 1 < limit) {
                    ++i // Skip the quoted character
                } else {
                    // We have a trailing backslash -- so it can't be quoting anything.
                    return false
                }
            }
            ++i
        }

        return true
    }
    override fun equals(otherObject: Any?): Boolean {
        // Do an instance check first as an optimization.
        if (this === otherObject) {
            return true
        }
        if (otherObject is EmailAddress) {
            val otherAddress = otherObject as EmailAddress?
            return toString() == otherAddress.toString()
        }
        return false
    }

    override fun hashCode(): Int {
        // Arbitrary hash code as a function of both host and user.
        return toString().hashCode()
    }

    // accessors
    fun isValid(): Boolean {
        return valid
    }

    fun getUser(): String? {
        return user
    }

    fun getHost(): String? {
        return host
    }

    // used to change the host on an email address and rechecks validity

    /**
     * Changes the host name of the email address and rechecks the address'
     * validity. Exercise caution when storing EmailAddress instances in
     * hash-keyed collections. Calling setHost() with a different host name will
     * change the return value of hashCode.
     *
     * @param hostName The new host name of the email address.
     */
    fun setHost(hostName: String) {
        host = hostName
        valid = isValidInternal()
    }

    companion object {
        // whitespace set: space, HT, LF, CR, FF, VT, NEL(0x85), LS(0x2028), PS(0x2029),
        // ZWJ(0x200D), U+FFEF, U+FFFD, U+FFFE, U+FFFF. The unicode-escape spelling is
        // not writable in a Kotlin string literal: the lexer decodes line-separator
        // escapes before parsing, so the set is built from code points instead.
        private val ANY_WHITESPACE = CharMatcher.anyOf(
            " " + 9.toChar() + 10.toChar() + 13.toChar() + 12.toChar() + 11.toChar() +
                133.toChar() + 8232.toChar() + 8233.toChar() + 8205.toChar() +
                65519.toChar() + 65533.toChar() + 65534.toChar() + 65535.toChar()
        )
        private val EMAIL_ALLOWED_CHARS = CharMatcher.inRange(0.toChar(), 31.toChar())
            .or(CharMatcher.`is`(127.toChar()))
            .or(CharMatcher.anyOf(" @,:<>"))
            .negate()

        /**
         * Helper method that checks whether the input text is valid email address.
         * TODO: This creates a new EmailAddress object each time
         * Need to make it more lightweight by pulling out the validation code into a static method.
         */
        @JvmStatic
        fun isValidEmail(emailText: String?): Boolean {
            return EmailAddress(emailText).isValid()
        }
    }
}
