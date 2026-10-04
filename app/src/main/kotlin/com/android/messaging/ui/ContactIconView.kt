/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 * Copyright (C) 2026 The Android Open Source Project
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
package com.android.messaging.ui

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.android.messaging.R
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.datamodel.media.AvatarGroupRequestDescriptor
import com.android.messaging.datamodel.media.AvatarRequestDescriptor
import com.android.messaging.util.Assert
import com.android.messaging.util.AvatarUriUtil
import com.android.messaging.util.ContactUtil

/**
 * A view used to render contact icons. This class derives from AsyncImageView, so it loads contact
 * icons from MediaResourceManager, and it handles more rendering logic than an AsyncImageView
 * (draws a circular bitmap).
 */
class ContactIconView(context: Context, attrs: AttributeSet) : AsyncImageView(context, attrs) {
    val mIconSize: Int
    private val mColorPressedId: Int

    private var mContactId: Long = 0
    private var mContactLookupKey: String? = null
    private var mNormalizedDestination: String? = null
    private var mAvatarUri: Uri? = null
    private var mDisableClickHandler = false

    init {
        val resources = context.resources
        val a = context.obtainStyledAttributes(attrs, R.styleable.ContactIconView)

        val iconSizeId = a.getInt(R.styleable.ContactIconView_contactIconSize, 0)
        var iconSize: Int
        when (iconSizeId) {
            NORMAL_ICON_SIZE_ID -> iconSize = resources.getDimension(
                R.dimen.contact_icon_view_normal_size
            ).toInt()
            LARGE_ICON_SIZE_ID -> iconSize = resources.getDimension(
                R.dimen.contact_icon_view_large_size
            ).toInt()
            SMALL_ICON_SIZE_ID -> iconSize = resources.getDimension(
                R.dimen.contact_icon_view_small_size
            ).toInt()
            else -> {
                // For the compiler, something has to be set even with the assert.
                iconSize = 0
                Assert.fail("Unsupported ContactIconView icon size attribute")
            }
        }
        mIconSize = iconSize
        mColorPressedId = resources.getColor(
            R.color.contact_avatar_pressed_color,
            context.theme
        )

        setImage(null)
        a.recycle()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            setColorFilter(mColorPressedId)
        } else {
            clearColorFilter()
        }
        return super.onTouchEvent(event)
    }

    /**
     * Method which allows the automatic hookup of a click handler when the Uri is changed
     */
    fun setImageClickHandlerDisabled(isHandlerDisabled: Boolean) {
        mDisableClickHandler = isHandlerDisabled
        setOnClickListener(null)
        isClickable = false
    }

    /**
     * A convenience method that sets the URI of the contact icon by creating a new image request.
     */
    fun setImageResourceUri(uri: Uri?) {
        setImageResourceUri(uri, 0, null, null)
    }

    fun setImageResourceUri(uri: Uri?, contactId: Long,
                            contactLookupKey: String?, normalizedDestination: String?) {
        if (uri == null) {
            setImageResourceId(null)
        } else {
            val avatarType = AvatarUriUtil.getAvatarType(uri)
            if (AvatarUriUtil.TYPE_GROUP_URI == avatarType) {
                setImageResourceId(AvatarGroupRequestDescriptor(uri, mIconSize, mIconSize))
            } else {
                setImageResourceId(AvatarRequestDescriptor(uri, mIconSize, mIconSize))
            }
        }

        mContactId = contactId
        mContactLookupKey = contactLookupKey
        mNormalizedDestination = normalizedDestination
        mAvatarUri = uri

        maybeInitializeOnClickListener()
    }

    protected fun maybeInitializeOnClickListener() {
        if ((mContactId > ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED &&
                    !TextUtils.isEmpty(mContactLookupKey)) ||
            !TextUtils.isEmpty(mNormalizedDestination)
        ) {
            if (!mDisableClickHandler) {
                setOnClickListener { view: View? ->
                    ContactUtil.showOrAddContact(view, mContactId,
                        mContactLookupKey, mAvatarUri, mNormalizedDestination)
                }
            }
        } else {
            // This should happen when the phone number is not in the user's contacts or it is a
            // group conversation, group conversations don't have contact phone numbers. If this
            // is the case then absorb the click to prevent propagation.
            setOnClickListener(null)
        }
    }

    companion object {
        private const val NORMAL_ICON_SIZE_ID = 0
        private const val LARGE_ICON_SIZE_ID = 1
        private const val SMALL_ICON_SIZE_ID = 2
    }
}
