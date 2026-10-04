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

package com.android.messaging.sms

import android.content.ContentValues

import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

import java.io.IOException

/*
 * XML processor for the following files:
 * 1. res/xml/apns.xml
 * 2. res/xml/mms_config.xml (or related overlay files)
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(SAX 事件循环与 mms_config 键值处理逐行保留)。
 */
class ApnsXmlProcessor private constructor(private val mInputParser: XmlPullParser) {
    interface MmsConfigHandler {
        fun process(mccMnc: String?, key: String?, value: String?, type: String?)
    }

    // Handler to process one mms_config key/value pair
    private var mMmsConfigHandler: MmsConfigHandler? = null

    private val mLogStringBuilder = StringBuilder()

    fun setMmsConfigHandler(handler: MmsConfigHandler?): ApnsXmlProcessor {
        mMmsConfigHandler = handler
        return this
    }

    /**
     * Move XML parser forward to next event type or the end of doc
     *
     * @return The final event type we meet
     */
    @Throws(XmlPullParserException::class, IOException::class)
    private fun advanceToNextEvent(eventType: Int): Int {
        while (true) {
            val nextEvent = mInputParser.next()
            if (nextEvent == eventType ||
                nextEvent == XmlPullParser.END_DOCUMENT
            ) {
                return nextEvent
            }
        }
    }

    fun process() {
        try {
            // Find the first element
            if (advanceToNextEvent(XmlPullParser.START_TAG) != XmlPullParser.START_TAG) {
                throw XmlPullParserException("ApnsXmlProcessor: expecting start tag @" +
                    xmlParserDebugContext())
            }
            // A single ContentValues object for holding the parsing result of
            // an apn element
            val values = ContentValues()
            val tagName = mInputParser.name
            // Top level tag can be "mms_config" (mms_config.xml)
            if (TAG_MMS_CONFIG == tagName) {
                // mms_config.xml resource
                processMmsConfig()
            }
        } catch (e: IOException) {
            LogUtil.e(TAG, "ApnsXmlProcessor: I/O failure " + e, e)
        } catch (e: XmlPullParserException) {
            LogUtil.e(TAG, "ApnsXmlProcessor: parsing failure " + e, e)
        }
    }

    /**
     * @return The debugging information of the parser's current position
     */
    private fun xmlParserDebugContext(): String {
        mLogStringBuilder.setLength(0)
        try {
            val eventType = mInputParser.eventType
            mLogStringBuilder.append(xmlParserEventString(eventType))
            if (eventType == XmlPullParser.START_TAG ||
                eventType == XmlPullParser.END_TAG ||
                eventType == XmlPullParser.TEXT
            ) {
                mLogStringBuilder.append('<').append(mInputParser.name)
                for (i in 0 until mInputParser.attributeCount) {
                    mLogStringBuilder.append(' ')
                        .append(mInputParser.getAttributeName(i))
                        .append('=')
                        .append(mInputParser.getAttributeValue(i))
                }
                mLogStringBuilder.append("/>")
            }
            return mLogStringBuilder.toString()
        } catch (e: XmlPullParserException) {
            LogUtil.e(TAG, "xmlParserDebugContext: " + e, e)
        }
        return "Unknown"
    }

    /**
     * Process one mms_config.
     */
    @Throws(IOException::class, XmlPullParserException::class)
    private fun processMmsConfig() {
        // Get the mcc and mnc attributes
        val canonicalMccMnc = PhoneUtils.canonicalizeMccMnc(
            mInputParser.getAttributeValue(null, "mcc"),
            mInputParser.getAttributeValue(null, "mnc"))
        // We are at the start tag
        while (true) {
            var nextEvent: Int
            // Skipping spaces
            while (mInputParser.next().also { nextEvent = it } == XmlPullParser.TEXT) {
            }
            if (nextEvent == XmlPullParser.START_TAG) {
                // Parse one mms config key/value
                processMmsConfigKeyValue(canonicalMccMnc)
            } else if (nextEvent == XmlPullParser.END_TAG) {
                break
            } else {
                throw XmlPullParserException("MmsConfig: expecting start or end tag @" +
                    xmlParserDebugContext())
            }
        }
    }

    /**
     * Process one mms_config key/value pair
     *
     * @param mccMnc The mcc and mnc of this mms_config
     */
    @Throws(IOException::class, XmlPullParserException::class)
    private fun processMmsConfigKeyValue(mccMnc: String?) {
        val key = mInputParser.getAttributeValue(null, "name")
        // We are at the start tag, the name of the tag is the type
        // e.g. <int name="key">value</int>
        val type = mInputParser.name
        var nextEvent = mInputParser.next()
        var value: String? = null
        if (nextEvent == XmlPullParser.TEXT) {
            value = mInputParser.text
            nextEvent = mInputParser.next()
        }
        if (nextEvent != XmlPullParser.END_TAG) {
            throw XmlPullParserException("ApnsXmlProcessor: expecting end tag @" +
                xmlParserDebugContext())
        }
        // We are done parsing one mms_config key/value, call the handler
        mMmsConfigHandler?.process(mccMnc, key, value, type)
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        private const val TAG_MMS_CONFIG = "mms_config"

        @JvmStatic
        fun get(parser: XmlPullParser?): ApnsXmlProcessor {
            Assert.notNull(parser)
            return ApnsXmlProcessor(parser!!)
        }

        private fun xmlParserEventString(event: Int): String {
            return when (event) {
                XmlPullParser.START_DOCUMENT -> "START_DOCUMENT"
                XmlPullParser.END_DOCUMENT -> "END_DOCUMENT"
                XmlPullParser.START_TAG -> "START_TAG"
                XmlPullParser.END_TAG -> "END_TAG"
                XmlPullParser.TEXT -> "TEXT"
                else -> event.toString()
            }
        }
    }
}
