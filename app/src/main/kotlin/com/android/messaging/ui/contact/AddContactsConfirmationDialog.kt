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
package com.android.messaging.ui.contact

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.net.Uri
import android.view.LayoutInflater
import android.widget.Button
import android.widget.TextView
import com.android.messaging.R
import com.android.messaging.ui.ContactIconView
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.AccessibilityUtil

/**
 * S7b L3a:Java -> Kotlin 逐行搬移(ContactUtil.showOrAddContact 的未存联系人确认层;
 * 布局 add_contacts_confirmation_dialog_body 与 ContactIconView 头像链在岗)。
 */
class AddContactsConfirmationDialog(
    private val mContext: Context,
    private val mAvatarUri: Uri?,
    private val mNormalizedDestination: String
) : DialogInterface.OnClickListener {

    fun show() {
        val confirmAddContactStringId = R.string.add_contact_confirmation
        val cancelStringId = android.R.string.cancel
        val alertDialog = AlertDialog.Builder(mContext, R.style.AlertDialogTheme)
            .setTitle(R.string.add_contact_confirmation_dialog_title)
            .setView(createBodyView())
            .setPositiveButton(confirmAddContactStringId, this)
            .setNegativeButton(cancelStringId, null)
            .create()
        alertDialog.show()
        val resources = mContext.resources
        val cancelButton = alertDialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        cancelButton?.setTextColor(
            resources.getColor(R.color.contact_picker_button_text_color, mContext.theme)
        )
        val addButton = alertDialog.getButton(DialogInterface.BUTTON_POSITIVE)
        addButton?.setTextColor(
            resources.getColor(R.color.contact_picker_button_text_color, mContext.theme)
        )
    }

    override fun onClick(dialog: DialogInterface?, which: Int) {
        UIIntents.get().launchAddContactActivity(mContext, mNormalizedDestination)
    }

    private fun createBodyView(): android.view.View {
        val view = LayoutInflater.from(mContext).inflate(
            R.layout.add_contacts_confirmation_dialog_body, null
        )
        val iconView = view.findViewById<ContactIconView>(R.id.contact_icon)
        iconView.setImageResourceUri(mAvatarUri)
        val textView = view.findViewById<TextView>(R.id.participant_name)
        textView.text = mNormalizedDestination
        // Accessibility reason : in case phone numbers are mixed in the display name,
        // we need to vocalize it for talkback.
        val vocalizedDisplayName = AccessibilityUtil.getVocalizedPhoneNumber(
            mContext.resources, mNormalizedDestination
        )
        textView.contentDescription = vocalizedDisplayName
        return view
    }
}
