/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.text.TextUtils
import androidx.annotation.RequiresApi
import androidx.collection.ArrayMap
import com.android.messaging.R
import android.support.v7.mms.MmsManager
import com.android.messaging.sms.MmsSmsUtils
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber
import java.util.Locale
import java.util.Objects
import java.util.concurrent.ConcurrentHashMap

/**
 * This class abstracts away platform dependency of calling telephony related
 * platform APIs, mostly involving TelephonyManager, SubscriptionManager and
 * a bit of SmsManager.
 *
 * The class instance can only be obtained via the get(int subId) method parameterized
 * by a SIM subscription ID. On pre-L_MR1, the subId is not used and it has to be
 * the default subId (-1).
 *
 * A convenient getDefault() method is provided for default subId (-1) on any platform
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(归一化缓存 sCanonicalPhoneNumberCache 的
 * per-country ArrayMap 结构与 synchronized 块、E164 解析失败回退原号、libphonenumber
 * NATIONAL/INTERNATIONAL 选择链逐行保留;country 大写化保持默认 Locale 语义;
 * SubscriptionRunnable 以 fun interface 承载(BugleApplication 尾 lambda 零改));
 * TestFactory 的 PhoneUtils::new 构造器引用随主构造器保留)。
 */
open class PhoneUtils(val mSubId: Int) {
    // S13③:Factory 上下文改引导装配静态上下文(FactoryImpl.register
    // 传入的本就是同一 applicationContext)。
    private val mContext: Context = BugleStaticContext.get()
    private val mTelephonyManager: TelephonyManager =
        mContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val mSubscriptionManager: SubscriptionManager =
        mContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager

    /**
     * Get the SIM's country code
     *
     * @return the country code on the SIM
     */
    fun getSimCountry(): String? {
        val subInfo = getActiveSubscriptionInfo()
        if (subInfo != null) {
            val country = subInfo.countryIso
            if (TextUtils.isEmpty(country)) {
                return null
            }
            return country.uppercase(Locale.getDefault())
        }
        return null
    }

    /**
     * Get SIM's carrier name
     *
     * @return the carrier name of the SIM
     */
    fun getCarrierName(): String? {
        val subInfo = getActiveSubscriptionInfo()
        if (subInfo != null) {
            val displayName = subInfo.displayName
            if (!TextUtils.isEmpty(displayName)) {
                return displayName.toString()
            }
            val carrierName = subInfo.carrierName
            if (carrierName != null) {
                return carrierName.toString()
            }
        }
        return null
    }

    /**
     * Check if the SIM is roaming
     *
     * @return true if the SIM is in romaing state, false otherwise
     */
    fun isRoaming(): Boolean {
        return mSubscriptionManager.isNetworkRoaming(mSubId)
    }

    /**
     * Get the MCC and MNC in integer of the SIM's provider
     *
     * @return an array of two ints, [0] is the MCC code and [1] is the MNC code
     */
    fun getMccMnc(): IntArray {
        var mcc = 0
        var mnc = 0
        val subInfo = getActiveSubscriptionInfo()
        if (subInfo != null) {
            mcc = subInfo.mcc
            mnc = subInfo.mnc
        }
        return intArrayOf(mcc, mnc)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun getMccMncStr(): Array<String?> {
        var mcc: String? = null
        var mnc: String? = null
        val subInfo = getActiveSubscriptionInfo()
        if (subInfo != null) {
            mcc = subInfo.mccString
            mnc = subInfo.mncString
        }
        return arrayOf(mcc, mnc)
    }

    fun getSimOperatorNumeric(): String {
        // For L_MR1 we return the canonicalized (xxxxxx) string
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val (mcc,mnc) = getMccMncStr()
            return canonicalizeMccMnc(mcc = mcc,mnc = mnc)
        } else {
            return getMccMncString(getMccMnc())
        }
    }

    /**
     * Get the SIM's self raw number, i.e. not canonicalized
     *
     * @param allowOverride Whether to use the app's setting to override the self number
     * @return the original self number
     * @throws IllegalStateException if no active subscription on L-MR1+
     */
    fun getSelfRawNumber(allowOverride: Boolean): String? {
        if (allowOverride) {
            val userDefinedNumber = getNumberFromPrefs(mContext, mSubId)
            if (!TextUtils.isEmpty(userDefinedNumber)) {
                return userDefinedNumber
            }
        }

        val subInfo = getActiveSubscriptionInfo()
        if (subInfo != null) {
            val phoneNumber = subInfo.number
            if (TextUtils.isEmpty(phoneNumber) && LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                LogUtil.d(TAG, "SubscriptionInfo phone number for self is empty!")
            }
            return phoneNumber
        }
        LogUtil.w(TAG, "PhoneUtils.getSelfRawNumber: subInfo is null for $mSubId")
        throw IllegalStateException("No active subscription")
    }

    /**
     * Returns the "effective" subId, or the subId used in the context of actual messages,
     * conversations and subscription-specific settings, for the given "nominal" sub id.
     *
     * For pre-L-MR1 platform, this should always be
     * DEFAULT_SELF_SUB_ID;
     *
     * On the other hand, for L-MR1 and above, DEFAULT_SELF_SUB_ID will be mapped to the system
     * default subscription id for SMS.
     *
     * @param subId The input subId
     * @return the real subId if we can convert
     */
    fun getEffectiveSubId(subId: Int): Int {
        if (subId == DEFAULT_SELF_SUB_ID) {
            return getDefaultSmsSubscriptionId()
        }
        return subId
    }

    /**
     * Returns the number of active subscriptions in the device.
     */
    fun getActiveSubscriptionCount(): Int {
        return mSubscriptionManager.getActiveSubscriptionInfoCount()
    }

    /**
     * Get [SmsManager] instance
     *
     * @return the relevant SmsManager instance based on OS version and subId
     */
    fun getSmsManager(): SmsManager {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val smsManager = (mContext.getSystemService(SmsManager::class.java) as SmsManager)
            return smsManager.createForSubscriptionId(mSubId)
        } else{
            return SmsManager.getSmsManagerForSubscriptionId(mSubId)
        }

    }

    /**
     * Get the default SMS subscription id
     *
     * @return the default sub ID
     */
    fun getDefaultSmsSubscriptionId(): Int {
        val systemDefaultSubId = SmsManager.getDefaultSmsSubscriptionId()
        if (systemDefaultSubId < 0) {
            // Always use -1 for any negative subId from system
            return DEFAULT_SELF_SUB_ID
        }
        return systemDefaultSubId
    }

    /**
     * Returns if there's currently a system default SIM selected for sending SMS.
     */
    fun getHasPreferredSmsSim(): Boolean {
        return getDefaultSmsSubscriptionId() != DEFAULT_SELF_SUB_ID
    }

    /**
     * For L_MR1, system may return a negative subId. Convert this into our own
     * subId, so that we consistently use -1 for invalid or default.
     *
     * see b/18629526 and b/18670346
     *
     * @param intent The push intent from system
     * @param extraName The name of the sub id extra
     * @return the subId that is valid and meaningful for the app
     */
    fun getEffectiveIncomingSubIdFromSystem(intent: Intent, extraName: String): Int {
        return getEffectiveIncomingSubIdFromSystem(
            intent.getIntExtra(extraName, DEFAULT_SELF_SUB_ID)
        )
    }

    private fun getEffectiveIncomingSubIdFromSystem(subId: Int): Int {
        if (subId < 0) {
            if (getActiveSubscriptionCount() > 1) {
                // For multi-SIM device, we can not decide which SIM to use if system
                // does not know either. So just make it the invalid sub id.
                return DEFAULT_SELF_SUB_ID
            }
            // For single-SIM device, it must come from the only SIM we have
            return getDefaultSmsSubscriptionId()
        }
        return subId
    }

    /**
     * Get the subscription_id column value from a telephony provider cursor
     *
     * @param cursor The database query cursor
     * @param subIdIndex The index of the subId column in the cursor
     * @return the subscription_id column value from the cursor
     */
    fun getSubIdFromTelephony(cursor: Cursor, subIdIndex: Int): Int {
        return getEffectiveIncomingSubIdFromSystem(cursor.getInt(subIdIndex))
    }

    /**
     * Check if data roaming is enabled
     *
     * @return true if data roaming is enabled, false otherwise
     */
    fun isDataRoamingEnabled(): Boolean {
        val subInfo = getActiveSubscriptionInfo()
        if (subInfo == null) {
            // There is nothing we can do if system give us empty sub info
            LogUtil.e(
                TAG, "PhoneUtils.isDataRoamingEnabled: system return empty sub info for $mSubId"
            )
            return false
        }
        return subInfo.dataRoaming != SubscriptionManager.DATA_ROAMING_DISABLE
    }

    /**
     * Check if mobile data is enabled
     *
     * @return true if mobile data is enabled, false otherwise
     */
    fun isMobileDataEnabled(): Boolean {
        return mTelephonyManager.createForSubscriptionId(mSubId).isDataEnabled
    }

    /**
     * Get the set of self phone numbers, all normalized
     *
     * @return the set of normalized self phone numbers
     */
    fun getNormalizedSelfNumbers(): HashSet<String> {
        val numbers = HashSet<String>()
        for (info in getActiveSubscriptionInfoList()) {
            numbers.add(PhoneUtils.get(info.subscriptionId).getCanonicalForSelf(true /*allowOverride*/))
        }
        return numbers
    }

    /**
     * Get this SIM's information. Only applies to L_MR1 above
     *
     * @return the subscription info of the SIM
     */
    fun getActiveSubscriptionInfo(): SubscriptionInfo? {
        return try {
            val subInfo = mSubscriptionManager.getActiveSubscriptionInfo(mSubId)
            if (subInfo == null) {
                if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                    // This is possible if the sub id is no longer available.
                    LogUtil.d(
                        TAG, "PhoneUtils.getActiveSubscriptionInfo(): empty sub info for $mSubId"
                    )
                }
            }
            subInfo
        } catch (e: Exception) {
            LogUtil.e(
                TAG, "PhoneUtils.getActiveSubscriptionInfo: system exception for $mSubId", e
            )
            null
        }
    }

    /**
     * Get the list of active SIMs in system. Only applies to L_MR1 above
     *
     * @return the list of subscription info for all inserted SIMs
     */
    fun getActiveSubscriptionInfoList(): List<SubscriptionInfo> {
        val subscriptionInfos = mSubscriptionManager.getActiveSubscriptionInfoList()
        return Objects.requireNonNullElse(subscriptionInfos, EMPTY_SUBSCRIPTION_LIST)
    }

    /**
     * Register subscription change listener. Only applies to L_MR1 above
     *
     * @param listener The listener to register
     */
    fun registerOnSubscriptionsChangedListener(
        listener: SubscriptionManager.OnSubscriptionsChangedListener
    ) {
        mSubscriptionManager.addOnSubscriptionsChangedListener(listener)
    }

    /**
     * Check if this device supports SMS
     *
     * @return true if SMS is supported, false otherwise
     */
    fun isSmsCapable(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            mTelephonyManager.isDeviceSmsCapable
        } else {
            mTelephonyManager.isSmsCapable
        }
    }

    /**
     * Check if this device supports voice calling
     *
     * @return true if voice calling is supported, false otherwise
     */
    fun isVoiceCapable(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            mTelephonyManager.isDeviceVoiceCapable
        } else {
            mTelephonyManager.isVoiceCapable
        }
    }

    /**
     * Get the ISO country code from system locale setting
     *
     * @return the ISO country code from system locale
     */
    fun getSimOrDefaultLocaleCountry(): String? {
        var country = getSimCountry()
        if (country == null) {
            country = getLocaleCountry()
        }
        return country
    }

    /**
     * Canonicalize phone number using system locale country
     *
     * @param phoneText The phone number to canonicalize
     * @return the canonicalized number
     */
    fun getCanonicalBySystemLocale(phoneText: String): String {
        return getCanonicalByCountry(phoneText, getLocaleCountry())
    }

    /**
     * Canonicalize phone number using SIM's country, may fall back to system locale country
     * if SIM country can not be obtained
     *
     * @param phoneText The phone number to canonicalize
     * @return the canonicalized number
     */
    fun getCanonicalBySimLocale(phoneText: String): String {
        return getCanonicalByCountry(phoneText, getSimOrDefaultLocaleCountry())
    }

    /**
     * Canonicalize phone number using a country code.
     * This uses an internal cache per country to speed up.
     *
     * @param phoneText The phone number to canonicalize
     * @param country The ISO country code to use
     * @return the canonicalized number, or the original number if can't be parsed
     */
    private fun getCanonicalByCountry(phoneText: String, country: String?): String {
        Assert.notNull(phoneText)

        var canonicalNumber = getCanonicalFromCache(phoneText, country)
        if (canonicalNumber != null) {
            return canonicalNumber
        }
        canonicalNumber = getValidE164Number(phoneText, country)
        if (canonicalNumber == null) {
            // If we can't normalize this number, we just use the display string number.
            // This is possible for short codes and other non-localizable numbers.
            canonicalNumber = phoneText
        }
        putCanonicalToCache(phoneText, country, canonicalNumber)
        return canonicalNumber
    }

    /**
     * Canonicalize the self (per SIM) phone number
     *
     * @param allowOverride whether to use the override number in app settings
     * @return the canonicalized self phone number
     */
    fun getCanonicalForSelf(allowOverride: Boolean): String {
        var selfNumber: String? = null
        try {
            selfNumber = getSelfRawNumber(allowOverride)
        } catch (e: IllegalStateException) {
            // continue;
        }
        if (selfNumber == null) {
            return ""
        }
        return getCanonicalBySimLocale(selfNumber)
    }

    /**
     * Format a phone number for displaying, using system locale country.
     * If the country code matches between the system locale and the input phone number,
     * it will be formatted into NATIONAL format, otherwise, the INTERNATIONAL format
     *
     * @param phoneText The original phone text
     * @return formatted number
     */
    fun formatForDisplay(phoneText: String): String {
        // Only format a valid number which length >=6
        if (TextUtils.isEmpty(phoneText) ||
            phoneText.replace("\\D".toRegex(), "").length <
            MINIMUM_PHONE_NUMBER_LENGTH_TO_FORMAT
        ) {
            return phoneText
        }
        val phoneNumberUtil = PhoneNumberUtil.getInstance()
        val systemCountry = getLocaleCountry()
        val systemCountryCode = phoneNumberUtil.getCountryCodeForRegion(systemCountry)
        return try {
            val parsedNumber = phoneNumberUtil.parse(phoneText, systemCountry)
            val phoneNumberFormat =
                if (systemCountryCode > 0 && parsedNumber.countryCode == systemCountryCode)
                    PhoneNumberFormat.NATIONAL
                else PhoneNumberFormat.INTERNATIONAL
            phoneNumberUtil.format(parsedNumber, phoneNumberFormat)
        } catch (e: NumberParseException) {
            LogUtil.e(
                TAG, "PhoneUtils.formatForDisplay: invalid phone number " +
                    LogUtil.sanitizePII(phoneText) + " with country " + systemCountry
            )
            phoneText
        }
    }

    /**
     * Is Messaging the default SMS app?
     * - On KLP+ this checks the system setting.
     * - On JB (and below) this always returns true, since the setting was added in KLP.
     */
    fun isDefaultSmsApp(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = mContext.getSystemService(RoleManager::class.java)
            roleManager.isRoleAvailable(RoleManager.ROLE_SMS) &&
                roleManager.isRoleHeld(RoleManager.ROLE_SMS)
        } else {
            val configuredApplication = getDefaultSmsApp()
            mContext.packageName == configuredApplication
        }
    }

    /**
     * Get default SMS app package name
     *
     * @return the package name of default SMS app
     */
    fun getDefaultSmsApp(): String? {
        return Telephony.Sms.getDefaultSmsPackage(mContext)
    }

    /**
     * Determines if SMS is currently enabled on this device.
     * - Device must support SMS
     * - On KLP+ we must be set as the default SMS app
     */
    fun isSmsEnabled(): Boolean {
        return isSmsCapable() && isDefaultSmsApp()
    }

    /**
     * Returns the name of the default SMS app, or the empty string if there is
     * an error or there is no default app (e.g. JB and below).
     */
    fun getDefaultSmsAppLabel(): String {
        val packageName = getDefaultSmsApp()
        val pm = mContext.packageManager
        try {
            // Java 期 packageName 为 null 时 getApplicationInfo 处 NPE,!! 同位。
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(
                    packageName!!, android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                pm.getApplicationInfo(packageName!!, 0);
            }
            return pm.getApplicationLabel(appInfo).toString()
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            // Fall through and return empty string
        }
        return ""
    }

    /**
     * Gets the state of Airplane Mode.
     *
     * @return true if enabled.
     */
    fun isAirplaneModeOn(): Boolean {
        return Settings.Global.getInt(
            mContext.contentResolver,
            Settings.Global.AIRPLANE_MODE_ON, 0
        ) != 0
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        private const val MINIMUM_PHONE_NUMBER_LENGTH_TO_FORMAT = 6

        private val EMPTY_SUBSCRIPTION_LIST: List<SubscriptionInfo> = ArrayList()

        // S13③:ParticipantData 退场后 subId 哨兵迁址(值逐字保留——DEFAULT 自
        // android.support.v7.mms.MmsManager.DEFAULT_SUB_ID,OTHER_THAN = DEFAULT-1;
        // 消费方 DataStoreSettingsRepository/NoConfirmationSmsSendService/
        // PerSubscriptionSettingsActivity/UIIntentsImpl/MmsConfig 同批换型)。
        /** We always use -1 as default/invalid sub id although system may give us anything negative */
        const val DEFAULT_SELF_SUB_ID = MmsManager.DEFAULT_SUB_ID

        // This needs to be something apart from valid or DEFAULT_SELF_SUB_ID
        const val OTHER_THAN_SELF_SUB_ID = DEFAULT_SELF_SUB_ID - 1

        // The canonical phone number cache
        // Each country gets its own cache. The following maps from ISO country code to
        // the country's cache. Each cache maps from original phone number to canonicalized phone
        private val sCanonicalPhoneNumberCache =
            ArrayMap<String, ArrayMap<String, String>>()

        // S13③:per-subId 实例缓存自 FactoryImpl(FactoryImpl.java 期 sPhoneUtilsInstanceCacheLMR1
        // /FactoryImpl.kt:115-130)收编——FactoryImpl.getPhoneUtils 的哨兵解析(SmsManager
        // .getDefaultSmsSubscriptionId 回退)与 putIfAbsent 语义逐行保留。静态缓存跨测试存活
        // 语义原样(CharacterizationTestRule 每测试复位,见 resetInstanceCacheForTest)。
        private val sPhoneUtilsInstanceCacheLMR1 = ConcurrentHashMap<Int, PhoneUtils>()

        /**
         * Test-only:FactoryImpl 静态缓存在测试沙箱跨测试存活,rule 每测试清空(生产不调用)。
         * public 而非 internal:CharacterizationTestRule 为 Java 源集(internal 名修饰不可见)。
         */
        @JvmStatic
        fun resetInstanceCacheForTest() {
            sPhoneUtilsInstanceCacheLMR1.clear()
        }

        /**
         * A convenient get() method that uses the default SIM. Use this when SIM is
         * not relevant, e.g. isDefaultSmsApp
         *
         * @return an instance of PhoneUtils for default SIM
         */
        @JvmStatic
        fun getDefault(): PhoneUtils {
            return get(DEFAULT_SELF_SUB_ID)
        }

        /**
         * Get an instance of PhoneUtils associated with a specific SIM, which is also platform
         * specific.
         *
         * @param subId The SIM's subscription ID
         * @return the instance
         */
        @JvmStatic
        fun get(subId: Int): PhoneUtils {
            // FactoryImpl.getPhoneUtils(FactoryImpl.kt:115-130)的收编体(哨兵解析逐行)。
            var effectiveSubId = subId
            if (effectiveSubId == DEFAULT_SELF_SUB_ID) {
                effectiveSubId = SmsManager.getDefaultSmsSubscriptionId()
            }
            if (effectiveSubId < 0) {
                LogUtil.w(LogUtil.BUGLE_TAG, "PhoneUtils.getForLMR1(): invalid subId = $effectiveSubId")
                effectiveSubId = DEFAULT_SELF_SUB_ID
            }
            var instance = sPhoneUtilsInstanceCacheLMR1[effectiveSubId]
            if (instance == null) {
                instance = PhoneUtils(effectiveSubId)
                sPhoneUtilsInstanceCacheLMR1.putIfAbsent(effectiveSubId, instance)
            }
            return instance
        }

        private fun getLocaleCountry(): String? {
            val country = Locale.getDefault().country
            if (TextUtils.isEmpty(country)) {
                return null
            }
            return country.uppercase(Locale.getDefault())
        }

        // Get or set the cache of canonicalized phone numbers for a specific country
        private fun getOrAddCountryMapInCacheLocked(country: String?): ArrayMap<String, String> {
            var countryLocal = country
            if (countryLocal == null) {
                countryLocal = ""
            }
            var countryMap = sCanonicalPhoneNumberCache[countryLocal]
            if (countryMap == null) {
                countryMap = ArrayMap()
                sCanonicalPhoneNumberCache[countryLocal] = countryMap
            }
            return countryMap
        }

        // Get canonicalized phone number from cache
        private fun getCanonicalFromCache(phoneText: String, country: String?): String? {
            synchronized(sCanonicalPhoneNumberCache) {
                val countryMap = getOrAddCountryMapInCacheLocked(country)
                return countryMap[phoneText]
            }
        }

        // Put canonicalized phone number into cache
        private fun putCanonicalToCache(
            phoneText: String, country: String?,
            canonical: String
        ) {
            synchronized(sCanonicalPhoneNumberCache) {
                val countryMap = getOrAddCountryMapInCacheLocked(country)
                countryMap[phoneText] = canonical
            }
        }

        /**
         * Utility method to parse user input number into standard E164 number.
         *
         * @param phoneText Phone number text as input by user.
         * @param country ISO country code based on which to parse the number.
         * @return E164 phone number. Returns null in case parsing failed.
         */
        private fun getValidE164Number(phoneText: String, country: String?): String? {
            val phoneNumberUtil = PhoneNumberUtil.getInstance()
            try {
                val phoneNumber: PhoneNumber? = phoneNumberUtil.parse(phoneText, country)
                if (phoneNumber != null && phoneNumberUtil.isValidNumber(phoneNumber)) {
                    return phoneNumberUtil.format(phoneNumber, PhoneNumberFormat.E164)
                }
            } catch (e: NumberParseException) {
                LogUtil.e(
                    TAG, "PhoneUtils.getValidE164Number(): Not able to parse phone number " +
                        LogUtil.sanitizePII(phoneText) + " for country " + country
                )
            }
            return null
        }

        @JvmStatic
        fun getMccMncString(mccmnc: IntArray?): String {
            if (mccmnc == null || mccmnc.size != 2) {
                return "000000"
            }
            return String.format(Locale.getDefault(), "%03d%03d", mccmnc[0], mccmnc[1])
        }

        /**
         * S7b 设备修复:参数可空化回归 Java 语义——mms_config.xml 根标签无 mcc/mnc 属性时
         * ApnsXmlProcessor 传入 null,Java 期 Integer.parseInt(null) 抛 NumberFormatException
         * 被捕获后走 mcc+mnc 拼接("nullnull" 垃圾串,消费方 update 亦丢弃 mccMnc);
         * Kotlin 化时误标非空参数,编译器内建检查使该容忍路径变成启动 NPE。
         * Integer.parseInt 的平台参数接受 String?(null→NumberFormatException 同 Java)。
         */
        @JvmStatic
        fun canonicalizeMccMnc(mcc: String?, mnc: String?): String {
            try {
                return String.format(
                    Locale.getDefault(), "%03d%03d", Integer.parseInt(mcc),
                    Integer.parseInt(mnc)
                )
            } catch (e: NumberFormatException) {
                // Return invalid as is
                LogUtil.w(TAG, "canonicalizeMccMnc: invalid mccmnc:$mcc ,$mnc")
            }
            return mcc + mnc
        }

        /**
         * Returns whether the given destination is valid for sending SMS/MMS message.
         */
        @JvmStatic
        fun isValidSmsMmsDestination(destination: String): Boolean {
            return PhoneNumberUtils.isWellFormedSmsAddress(destination) ||
                MmsSmsUtils.isEmailAddress(destination)
        }

        /**
         * A convenience method for iterating through all active subscriptions
         *
         * @param runnable a [SubscriptionRunnable] for performing work on each subscription.
         */
        @JvmStatic
        fun forEachActiveSubscription(runnable: SubscriptionRunnable) {
            val subscriptionList = getDefault().getActiveSubscriptionInfoList()
            for (subscriptionInfo in subscriptionList) {
                runnable.runForSubscription(subscriptionInfo.subscriptionId)
            }
        }

        private fun getNumberFromPrefs(context: Context, subId: Int): String? {
            val prefs = BuglePrefs.getSubscriptionPrefs(subId)
            val mmsPhoneNumberPrefKey = context.getString(R.string.mms_phone_number_pref_key)
            val userDefinedNumber = prefs.getString(mmsPhoneNumberPrefKey, null)
            if (!TextUtils.isEmpty(userDefinedNumber)) {
                return userDefinedNumber
            }
            return null
        }
    }

    // fun interface:BugleApplication 的尾 lambda 调用点(Kotlin 无 Java 式 SAM 转换)
    fun interface SubscriptionRunnable {
        fun runForSubscription(subId: Int)
    }
}
