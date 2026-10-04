/*
 * Copyright (C) 2015 The Android Open Source Project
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

/**
 * Base class for data objects that will be bound to a piece of the UI
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(可见性等价改写见 isBound())。
 */
abstract class BindableData {
    /**
     * Called by Binding during unbind to allow data to proactively unregister callbacks
     * Data instance should release all listeners that may call back to the host UI
     */
    protected abstract fun unregisterListeners()

    /**
     * Key used to identify the piece of UI that the data is currently bound to
     */
    private var mBindingId: String? = null

    /**
     * Bind this data to the ui host - checks data is currently unbound
     */
    open fun bind(bindingId: String?) {
        if (isBound() || bindingId == null) {
            throw IllegalStateException()
        }
        mBindingId = bindingId
    }

    /**
     * Unbind this data from the ui host - checks that the data is currently bound to specified id
     */
    open fun unbind(bindingId: String?) {
        // Java 期 null bindingId 在 equals 处 NPE;此处 !! 同位(bindingId!! 仅在
        // Java 期必然 NPE 的路径触发)。
        if (!isBound(bindingId!!)) {
            throw IllegalStateException()
        }
        unregisterListeners()
        mBindingId = null
    }

    /**
     * Check to see if the data is bound to anything
     *
     * TODO: This should be package private because it's supposed to only be used by Binding,
     * however, several classes call this directly.  We want the classes to track what they are
     * bound to.
     *
     * Java 期为 protected(Binding.bind 经同包访问调用 data.isBound());Kotlin 无包私有、
     * protected 为类层级语义(泛型上界 T : BindableData 的调用面不可达),按 L3.3 先例
     * 等价改写为 public。
     */
    open fun isBound(): Boolean {
        return mBindingId != null
    }

    /**
     * Check to see if data is still bound with specified bindingId before calling over to ui
     */
    fun isBound(bindingId: String): Boolean {
        return bindingId == mBindingId
    }
}
