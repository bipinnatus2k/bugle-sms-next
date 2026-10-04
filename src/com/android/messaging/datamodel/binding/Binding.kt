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
package com.android.messaging.datamodel.binding

import java.util.concurrent.atomic.AtomicLong

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移。构造器 Java 包私有 → internal(同模块工场
 * BindingBase.createBinding 独占创建面);引用比较保持 ===(Java == 同位)。
 */
class Binding<T : BindableData> : BindingBase<T> {
    private var mBindingId: String? = null
    private var mData: T? = null
    private val mOwner: Any?
    private var mWasBound = false

    /**
     * Initialize a binding instance - the owner is typically the containing class
     */
    internal constructor(owner: Any?) {
        mOwner = owner
    }

    override val data: T
        get() {
            ensureBound()
            return mData!!
        }

    override fun isBound(): Boolean {
        // mData != null 蕴含 mBindingId != null(bind() 不变式);!! 仅落在
        // Java 期 equals 处 NPE 的同位路径。
        return mData != null && mData!!.isBound(mBindingId!!)
    }

    override fun isBound(data: T): Boolean {
        return isBound() && data === mData
    }

    override fun ensureBound() {
        if (!isBound()) {
            throw IllegalStateException("not bound; wasBound = $mWasBound")
        }
    }

    override fun ensureBound(data: T) {
        if (!isBound()) {
            throw IllegalStateException("not bound; wasBound = $mWasBound")
        } else if (data !== mData) {
            throw IllegalStateException("not bound to correct data $data vs $mData")
        }
    }

    override val bindingId: String?
        get() = mBindingId

    fun bind(data: T) {
        // Check both this binding and the data not already bound
        if (mData != null || data.isBound()) {
            throw IllegalStateException("already bound when binding to $data")
        }
        // Generate a unique identifier for this bind call
        mBindingId = java.lang.Long.toHexString(sBindingIdx.getAndIncrement())
        data.bind(mBindingId)
        mData = data
        mWasBound = true
    }

    fun unbind() {
        // Check this binding is bound and that data is bound to this binding
        if (mData == null || !mData!!.isBound(mBindingId!!)) {
            throw IllegalStateException("not bound when unbind")
        }
        mData!!.unbind(mBindingId)
        mData = null
        mBindingId = null
    }

    companion object {
        private val sBindingIdx = AtomicLong(System.currentTimeMillis() * 1000)
    }
}
