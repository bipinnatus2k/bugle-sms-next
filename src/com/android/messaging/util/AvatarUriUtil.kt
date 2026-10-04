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

import android.net.Uri
import android.net.Uri.Builder
import android.text.TextUtils
import com.android.messaging.datamodel.data.ParticipantData

/**
 * A helper utility for creating [Uri]s to describe what avatar to fetch or
 * generate and will help verify and extract information from avatar [Uri]s.
 *
 * There are three types of avatar [Uri].
 *
 * 1) Group Avatars - These are avatars which are used to represent a group conversation. Group
 * avatars uris are basically multiple avatar uri which can be any of the below types but not
 * another group avatar. The group avatars can hold anywhere from two to four avatars uri and can
 * be in any of the following format
 * messaging://avatar/g?p=<avatarUri>&p=<avatarUri2>
 * messaging://avatar/g?p=<avatarUri>&p=<avatarUri2>&p=<avatarUri3>
 * messaging://avatar/g?p=<avatarUri>&p=<avatarUri2>&p=<avatarUri3>&p=<avatarUri4>
 *
 * 2) Local Resource - A local resource avatar is use when there is a profile photo for the
 * participant. This can be any local resource.
 *
 * 3) Letter Tile - A letter tile is used when a participant has a name but no profile photo. A
 * letter tile will contain the first code point of the participant's name and a background color
 * based on the hash of the participant's full name. Letter tiles will be in the following format.
 * messaging://avatar/l?n=<fullName>
 *
 * 4) Default Avatars - These are avatars are used when the participant has no profile photo or
 * name. In these cases we use the default person icon with a color background. The color
 * background is based on a hash of the normalized phone number.
 *
 * 5) Default Background Avatars - This is a special case for Default Avatars where we use the
 * default background color for the default avatar.
 *
 * 6) SIM Selector Avatars - These are avatars used in the SIM selector. This may either be a
 * regular local resource avatar (2) or an avatar with a SIM identifier (i.e. SIM background with
 * a letter or a slot number).
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(uri 构造的 query 参数名逐字节保留;getSimColor/
 * getSimSelected/getSimIncoming 的 `as String` 直传保持 Java 期 null 透传语义
 * (Integer.valueOf(null)=NumberFormatException / Boolean.valueOf(null)=false 同位))。
 */
object AvatarUriUtil {
    private const val MAX_GROUP_PARTICIPANTS = 4

    const val TYPE_GROUP_URI = "g"
    const val TYPE_LOCAL_RESOURCE_URI = "r"
    const val TYPE_LETTER_TILE_URI = "l"
    const val TYPE_DEFAULT_URI = "d"
    const val TYPE_DEFAULT_BACKGROUND_URI = "b"
    const val TYPE_SIM_SELECTOR_URI = "s"

    private const val SCHEME = "messaging"
    private const val AUTHORITY = "avatar"
    private const val PARAM_NAME = "n"
    private const val PARAM_PRIMARY_URI = "m"
    private const val PARAM_FALLBACK_URI = "f"
    private const val PARAM_PARTICIPANT = "p"
    private const val PARAM_IDENTIFIER = "i"
    private const val PARAM_SIM_COLOR = "c"
    private const val PARAM_SIM_SELECTED = "s"
    private const val PARAM_SIM_INCOMING = "g"

    @JvmField
    val DEFAULT_BACKGROUND_AVATAR: Uri = Builder().scheme(SCHEME)
        .authority(AUTHORITY).appendPath(TYPE_DEFAULT_BACKGROUND_URI).build()

    /**
     * Creates an avatar uri based on a list of ParticipantData. The list of participants may not
     * be null or empty. Depending on the size of the list either a group avatar uri will be create
     * or an individual's avatar will be created. This will never return a null uri.
     */
    @JvmStatic
    fun createAvatarUri(participants: List<ParticipantData>): Uri {
        Assert.notNull(participants)
        Assert.isTrue(participants.isNotEmpty())

        if (participants.size == 1) {
            return createAvatarUri(participants[0])
        }

        val numParticipants = Math.min(participants.size, MAX_GROUP_PARTICIPANTS)
        val avatarUris = ArrayList<Uri>(numParticipants)
        for (i in 0 until numParticipants) {
            avatarUris.add(createAvatarUri(participants[i]))
        }
        return joinAvatarUriToGroup(avatarUris)
    }

    /**
     * Joins together a list of valid avatar uri into a group uri.The list of participants may not
     * be null or empty. If a lit of one is given then the first element will be return back
     * instead of a group avatar uri. All uris in the list must be a valid avatar uri. This will
     * never return a null uri.
     */
    @JvmStatic
    fun joinAvatarUriToGroup(avatarUris: List<Uri>): Uri {
        Assert.notNull(avatarUris)
        Assert.isTrue(avatarUris.isNotEmpty())

        if (avatarUris.size == 1) {
            val firstAvatar = avatarUris[0]
            Assert.isTrue(isAvatarUri(firstAvatar))
            return firstAvatar
        }

        val builder = Builder()
        builder.scheme(SCHEME)
        builder.authority(AUTHORITY)
        builder.appendPath(TYPE_GROUP_URI)
        val numParticipants = Math.min(avatarUris.size, MAX_GROUP_PARTICIPANTS)
        for (i in 0 until numParticipants) {
            val uri = avatarUris[i]
            Assert.notNull(uri)
            Assert.isTrue(UriUtil.isLocalResourceUri(uri) || isAvatarUri(uri))
            builder.appendQueryParameter(PARAM_PARTICIPANT, uri.toString())
        }
        return builder.build()
    }

    /**
     * Creates an avatar uri based on ParticipantData which may not be null and expected to have
     * profilePhotoUri, fullName and normalizedDestination populated. This will never return a null
     * uri.
     */
    @JvmStatic
    fun createAvatarUri(participant: ParticipantData): Uri {
        Assert.notNull(participant)
        val photoUriString = participant.getProfilePhotoUri()
        val profilePhotoUri = if (photoUriString == null) null else Uri.parse(photoUriString)
        val name = participant.getFullName()
        val destination = participant.getNormalizedDestination()
        val contactLookupKey = participant.getLookupKey()
        return createAvatarUri(profilePhotoUri, name, destination, contactLookupKey)
    }

    /**
     * Creates an avatar uri based on a the input data.
     */
    @JvmStatic
    fun createAvatarUri(
        profilePhotoUri: Uri?, name: CharSequence?,
        defaultIdentifier: String?, contactLookupKey: String?
    ): Uri {
        val generatedUri: Uri
        if (name != null && !TextUtils.isEmpty(name) &&
            Character.isLetter(name[0])
        ) {
            generatedUri = fromName(name, contactLookupKey)
        } else {
            val identifier =
                if (TextUtils.isEmpty(contactLookupKey)) defaultIdentifier else contactLookupKey
            generatedUri = fromIdentifier(identifier)
        }

        if (profilePhotoUri != null) {
            if (UriUtil.isLocalResourceUri(profilePhotoUri)) {
                return fromLocalResourceWithFallback(profilePhotoUri, generatedUri)
            } else {
                return profilePhotoUri
            }
        } else {
            return generatedUri
        }
    }

    /**
     * Creates an avatar URI used for the SIM selector.
     * @param participantData the self participant data for an <i>active</i> SIM
     * @param slotIdentifier when null, this will simply use a regular avatar; otherwise, the
     * first letter of slotIdentifier will be used for the icon.
     * @param selected is this the currently selected SIM?
     * @param incoming is this for an incoming message or outgoing message?
     */
    @JvmStatic
    fun createAvatarUri(
        participantData: ParticipantData,
        slotIdentifier: String?, selected: Boolean, incoming: Boolean
    ): Uri {
        Assert.notNull(participantData)
        Assert.isTrue(participantData.isActiveSubscription())
        Assert.isTrue(
            !TextUtils.isEmpty(slotIdentifier) ||
                !TextUtils.isEmpty(participantData.getProfilePhotoUri())
        )
        if (TextUtils.isEmpty(slotIdentifier)) {
            return createAvatarUri(participantData)
        }

        return createSimIconUri(
            slotIdentifier!!, selected, participantData.getSubscriptionColor(),
            incoming
        )
    }

    private fun createSimIconUri(
        slotIdentifier: String, selected: Boolean,
        subColor: Int, incoming: Boolean
    ): Uri {
        val builder = Builder()
        builder.scheme(SCHEME)
        builder.authority(AUTHORITY)
        builder.appendPath(TYPE_SIM_SELECTOR_URI)
        builder.appendQueryParameter(PARAM_IDENTIFIER, slotIdentifier)
        builder.appendQueryParameter(PARAM_SIM_COLOR, subColor.toString())
        builder.appendQueryParameter(PARAM_SIM_SELECTED, selected.toString())
        builder.appendQueryParameter(PARAM_SIM_INCOMING, incoming.toString())
        return builder.build()
    }

    /**
     * Creates an avatar uri from the given local resource Uri, followed by a fallback Uri in case
     * the local resource one could not be loaded.
     */
    private fun fromLocalResourceWithFallback(
        profilePhotoUri: Uri,
        fallbackUri: Uri
    ): Uri {
        Assert.notNull(profilePhotoUri)
        Assert.notNull(fallbackUri)
        val builder = Builder()
        builder.scheme(SCHEME)
        builder.authority(AUTHORITY)
        builder.appendPath(TYPE_LOCAL_RESOURCE_URI)
        builder.appendQueryParameter(PARAM_PRIMARY_URI, profilePhotoUri.toString())
        builder.appendQueryParameter(PARAM_FALLBACK_URI, fallbackUri.toString())
        return builder.build()
    }

    private fun fromName(name: CharSequence, contactLookupKey: String?): Uri {
        Assert.notNull(name)
        val builder = Builder()
        builder.scheme(SCHEME)
        builder.authority(AUTHORITY)
        builder.appendPath(TYPE_LETTER_TILE_URI)
        val nameString = name.toString()
        builder.appendQueryParameter(PARAM_NAME, nameString)
        val identifier =
            if (TextUtils.isEmpty(contactLookupKey)) nameString else contactLookupKey
        builder.appendQueryParameter(PARAM_IDENTIFIER, identifier)
        return builder.build()
    }

    private fun fromIdentifier(identifier: String?): Uri {
        val builder = Builder()
        builder.scheme(SCHEME)
        builder.authority(AUTHORITY)
        builder.appendPath(TYPE_DEFAULT_URI)
        builder.appendQueryParameter(PARAM_IDENTIFIER, identifier)
        return builder.build()
    }

    @JvmStatic
    fun isAvatarUri(uri: Uri): Boolean {
        Assert.notNull(uri)
        return uri != null && TextUtils.equals(SCHEME, uri.scheme) &&
            TextUtils.equals(AUTHORITY, uri.authority)
    }

    @JvmStatic
    fun getAvatarType(uri: Uri): String? {
        Assert.notNull(uri)
        val path = uri.pathSegments
        return if (path.isEmpty()) null else path[0]
    }

    @JvmStatic
    fun getIdentifier(uri: Uri): String? {
        Assert.notNull(uri)
        return uri.getQueryParameter(PARAM_IDENTIFIER)
    }

    @JvmStatic
    fun getName(uri: Uri): String? {
        Assert.notNull(uri)
        return uri.getQueryParameter(PARAM_NAME)
    }

    @JvmStatic
    fun getGroupParticipantUris(uri: Uri): List<String> {
        Assert.notNull(uri)
        return uri.getQueryParameters(PARAM_PARTICIPANT)
    }

    @JvmStatic
    fun getSimColor(uri: Uri): Int {
        Assert.notNull(uri)
        // Java 期 queryParameter 缺失时 Integer.valueOf(null) 抛 NumberFormatException;
        // as String 直传保持同位。
        return Integer.valueOf(uri.getQueryParameter(PARAM_SIM_COLOR) as String)
    }

    @JvmStatic
    fun getSimSelected(uri: Uri): Boolean {
        Assert.notNull(uri)
        // Java 期 Boolean.valueOf(null) 返回 false;as String 直传保持同位。
        return java.lang.Boolean.valueOf(uri.getQueryParameter(PARAM_SIM_SELECTED) as String)
    }

    @JvmStatic
    fun getSimIncoming(uri: Uri): Boolean {
        Assert.notNull(uri)
        // Java 期 Boolean.valueOf(null) 返回 false;as String 直传保持同位。
        return java.lang.Boolean.valueOf(uri.getQueryParameter(PARAM_SIM_INCOMING) as String)
    }

    @JvmStatic
    fun getPrimaryUri(uri: Uri): Uri? {
        Assert.notNull(uri)
        val primaryUriString = uri.getQueryParameter(PARAM_PRIMARY_URI)
        return if (primaryUriString == null) null else Uri.parse(primaryUriString)
    }

    @JvmStatic
    fun getFallbackUri(uri: Uri): Uri? {
        Assert.notNull(uri)
        val fallbackUriString = uri.getQueryParameter(PARAM_FALLBACK_URI)
        return if (fallbackUriString == null) null else Uri.parse(fallbackUriString)
    }
}
