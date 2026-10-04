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

package com.android.messaging.datamodel;

import android.provider.BaseColumns;
import android.support.v7.mms.pdu.ContentType;

import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseHelper.PartColumns;
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns;

/**
 * S7b L2.2:photoviewer 的 UI 查询消费面已死(provider + vendor builder 删除),本类仅余
 * legacy schema 视图定义职责(唯一读者 DatabaseHelper create 列表 + SchemaParityTest 字节级
 * parity;删除须与 :core:data 的 Room view 同步)。S7b L2.4:PhotoViewColumns 别名常量
 * (vendor photoviewer)内联为字面量,字节级 SQL 不变。
 */
public class ConversationImagePartsView {
    private static final String VIEW_NAME = "conversation_image_parts_view";

    private static final String CREATE_SQL = "CREATE VIEW " +
            VIEW_NAME + " AS SELECT "
            + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.CONVERSATION_ID
            + " as " + Columns.CONVERSATION_ID + ", "
            + DatabaseHelper.PARTS_TABLE + '.' + PartColumns.CONTENT_URI
            + " as " + Columns.URI + ", "
            + DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.FULL_NAME
            + " as " + Columns.SENDER_FULL_NAME + ", "
            + DatabaseHelper.PARTS_TABLE + '.' + PartColumns.CONTENT_URI
            + " as " + Columns.CONTENT_URI + ", "
            // Use NULL as the thumbnail uri
            + " NULL as " + Columns.THUMBNAIL_URI + ", "
            + DatabaseHelper.PARTS_TABLE + '.' + PartColumns.CONTENT_TYPE
            + " as " + Columns.CONTENT_TYPE + ", "
            //
            // Columns in addition to those specified by PhotoContract
            //
            + DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.DISPLAY_DESTINATION
            + " as " + Columns.DISPLAY_DESTINATION + ", "
            + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RECEIVED_TIMESTAMP
            + " as " + Columns.RECEIVED_TIMESTAMP + ", "
            + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.STATUS
            + " as " + Columns.STATUS + " "

            + " FROM " + DatabaseHelper.MESSAGES_TABLE + " LEFT JOIN " + DatabaseHelper.PARTS_TABLE
            + " ON (" + DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns._ID
            + "=" + DatabaseHelper.PARTS_TABLE + "." + PartColumns.MESSAGE_ID + ") "
            + " LEFT JOIN " + DatabaseHelper.PARTICIPANTS_TABLE + " ON ("
            + DatabaseHelper.MESSAGES_TABLE + '.' +  MessageColumns.SENDER_PARTICIPANT_ID
            + '=' + DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns._ID + ")"

            // "content_type like 'image/%'"
            + " WHERE " + DatabaseHelper.PARTS_TABLE + "." + PartColumns.CONTENT_TYPE
            + " like '" + ContentType.IMAGE_PREFIX + "%'"

            + " ORDER BY "
            + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RECEIVED_TIMESTAMP + " ASC, "
            + DatabaseHelper.PARTS_TABLE + '.' + PartColumns._ID + " ASC";

    static class Columns implements BaseColumns {
        static final String CONVERSATION_ID = MessageColumns.CONVERSATION_ID;
        // vendor PhotoContract.PhotoViewColumns 字面量内联(别名须与 Room view 逐字节一致)。
        static final String URI = "uri";
        static final String SENDER_FULL_NAME = "_display_name"; // OpenableColumns.DISPLAY_NAME
        static final String CONTENT_URI = "contentUri";
        static final String THUMBNAIL_URI = "thumbnailUri";
        static final String CONTENT_TYPE = "contentType";
        // Columns in addition to those specified by PhotoContract
        static final String DISPLAY_DESTINATION = ParticipantColumns.DISPLAY_DESTINATION;
        static final String RECEIVED_TIMESTAMP = MessageColumns.RECEIVED_TIMESTAMP;
        static final String STATUS = MessageColumns.STATUS;
    }

    static String getViewName() {
        return VIEW_NAME;
    }

    static String getCreateSql() {
        return CREATE_SQL;
    }
}
