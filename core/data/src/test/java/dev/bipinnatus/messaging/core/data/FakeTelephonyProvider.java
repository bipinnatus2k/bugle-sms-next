/*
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
package dev.bipinnatus.messaging.core.data;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * S6/C2 的 telephony 替身:从 :app 的 C1 测试资产复制(包名调整),并按 C2 读面扩展两张表
 * —— part(content://mms/part,DatabaseMessages.MmsPart 投影的落点)与 addr
 * (content://mms/&lt;id&gt;/addr,MmsUtils.getMmsSender 的群发发件人查询落点)。
 * 原件归 C1,不许改;本副本只增不改(C1 六场景行为逐字保留)。
 *
 * <p>Backed by a private in-memory SQLite database with six tables — sms / mms / part / addr /
 * threads / canonical_addresses — so the legacy hand-built selections (time windows, type
 * filters, "count()", IN-chains) run VERBATIM instead of being re-implemented in Java.
 * Register one instance per authority: "sms", "mms" and "mms-sms" (threads + canonical
 * addresses):
 *
 * <pre>{@code
 *   final FakeTelephonyProvider sms = FakeTelephonyProvider.create("sms");
 * }</pre>
 *
 * <p>Tests seed rows straight into {@link #db()} (schema below; MMS "date" is in SECONDS —
 * the legacy loader multiplies by 1000; SMS "date" is in MILLIS). {@link #setFailQueries}
 * simulates provider failures for the SYNC_FAILED characterization path.
 */
public class FakeTelephonyProvider extends ContentProvider {
    private SQLiteDatabase mDb;
    private volatile boolean mFailQueries;

    /** Creates, binds to {@code authority} and registers the provider with the app resolver. */
    public static FakeTelephonyProvider create(final String authority) {
        final FakeTelephonyProvider provider = new FakeTelephonyProvider();
        org.robolectric.android.controller.ContentProviderController
                .of(provider).create(authority);
        return provider;
    }

    /** The backing in-memory database (tests seed rows directly). */
    public SQLiteDatabase db() {
        return mDb;
    }

    /** When set, every query throws SQLiteException (sync aborts with SYNC_FAILED). */
    public void setFailQueries(final boolean failQueries) {
        mFailQueries = failQueries;
    }

    @Override
    public boolean onCreate() {
        mDb = SQLiteDatabase.create(null);
        mDb.execSQL("CREATE TABLE sms (_id INTEGER PRIMARY KEY, thread_id INTEGER,"
                + " address TEXT, body TEXT, date INTEGER, date_sent INTEGER,"
                + " protocol INTEGER, read INTEGER, seen INTEGER, status INTEGER,"
                + " type INTEGER, sub_id INTEGER)");
        mDb.execSQL("CREATE TABLE mms (_id INTEGER PRIMARY KEY, thread_id INTEGER,"
                + " msg_box INTEGER, sub TEXT, sub_cs INTEGER, m_size INTEGER,"
                + " date INTEGER, date_sent INTEGER, pri INTEGER, st INTEGER,"
                + " read INTEGER, seen INTEGER, ct_l TEXT, tr_id TEXT, m_type INTEGER,"
                + " exp INTEGER, resp_st INTEGER, retr_st INTEGER, sub_id INTEGER)");
        // C2:parts 表(列名照 telephony 缩写:mid/chset/ct/text,Mms.Part 契约)。
        mDb.execSQL("CREATE TABLE part (_id INTEGER PRIMARY KEY, mid INTEGER,"
                + " chset INTEGER, ct TEXT, text TEXT)");
        // C2:addr 表(content://mms/<id>/addr;type 137 = PduHeaders.FROM 发件人)。
        mDb.execSQL("CREATE TABLE addr (_id INTEGER PRIMARY KEY, msg_id INTEGER,"
                + " address TEXT, charset INTEGER, type INTEGER)");
        mDb.execSQL("CREATE TABLE threads (_id INTEGER PRIMARY KEY, recipient_ids TEXT)");
        mDb.execSQL("CREATE TABLE canonical_addresses (_id INTEGER PRIMARY KEY, address TEXT)");
        return true;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull final Uri uri, @Nullable final String[] projection,
            @Nullable final String selection, @Nullable final String[] selectionArgs,
            @Nullable final String sortOrder) {
        if (mFailQueries) {
            throw new SQLiteException("FakeTelephonyProvider: forced failure");
        }
        final List<String> segments = uri.getPathSegments();
        final String authority = uri.getAuthority();
        if ("sms".equals(authority)) {
            return mDb.query("sms", projection, selection, selectionArgs, null, null, sortOrder);
        }
        if ("mms".equals(authority)) {
            if (!segments.isEmpty() && "part".equals(segments.get(0))) {
                // content://mms/part(可带 /<id>)→ part 表。
                String sel = selection;
                if (segments.size() > 1) {
                    sel = (sel == null ? "" : sel + " AND ") + "_id=" + segments.get(1);
                }
                return mDb.query("part", projection, sel, selectionArgs, null, null, sortOrder);
            }
            if (segments.size() == 2 && "addr".equals(segments.get(1))) {
                // content://mms/<id>/addr → addr 表,按 URI 首段(消息 id)收窄
                // (真实 provider 以 URI 匹配收窄到 msg_id;legacy 选择子只写 type=FROM)。
                String sel = selection;
                sel = (sel == null ? "" : sel + " AND ") + "msg_id=" + segments.get(0);
                return mDb.query("addr", projection, sel, selectionArgs, null, null, sortOrder);
            }
            return mDb.query("mms", projection, selection, selectionArgs, null, null, sortOrder);
        }
        if ("mms-sms".equals(authority)) {
            final String first = segments.isEmpty() ? "" : segments.get(0);
            if ("canonical-address".equals(first)) {
                // Legacy reads the address via cursor.getString(0) with a null projection -
                // force the address column first when none was requested.
                final String[] proj =
                        (projection == null) ? new String[] {"address"} : projection;
                String sel = selection;
                if (segments.size() > 1) {
                    sel = (sel == null ? "" : sel + " AND ")
                            + "_id=" + uri.getLastPathSegment();
                }
                return mDb.query("canonical_addresses", proj, sel, null, null, null, sortOrder);
            }
            return mDb.query("threads", projection, selection, selectionArgs,
                    null, null, sortOrder);
        }
        throw new IllegalArgumentException("Unsupported authority: " + authority);
    }

    @Nullable
    @Override
    public Uri insert(@NonNull final Uri uri, @Nullable final ContentValues values) {
        final String table = tableFor(uri);
        final long id = mDb.insert(table, null, values);
        return Uri.withAppendedPath(uri, Long.toString(id));
    }

    @Override
    public int delete(@NonNull final Uri uri, @Nullable final String selection,
            @Nullable final String[] selectionArgs) {
        return mDb.delete(tableFor(uri), selection, selectionArgs);
    }

    @Override
    public int update(@NonNull final Uri uri, @Nullable final ContentValues values,
            @Nullable final String selection, @Nullable final String[] selectionArgs) {
        return mDb.update(tableFor(uri), values, selection, selectionArgs);
    }

    private String tableFor(final Uri uri) {
        final String authority = uri.getAuthority();
        final List<String> segments = uri.getPathSegments();
        if ("sms".equals(authority)) {
            return "sms";
        }
        if ("mms".equals(authority)) {
            if (!segments.isEmpty() && "part".equals(segments.get(0))) {
                return "part";
            }
            return "mms";
        }
        throw new IllegalArgumentException("Unsupported authority: " + authority);
    }

    @Nullable
    @Override
    public String getType(@NonNull final Uri uri) {
        return null;
    }
}
