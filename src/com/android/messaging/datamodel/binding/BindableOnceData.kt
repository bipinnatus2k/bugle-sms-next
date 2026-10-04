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

/**
 * A BindableData that's only used to be bound once. If the client needs to rebind, it needs
 * to create a new instance of the BindableOnceData.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(Java 唯一子类 BindableMediaRequest 保持 Java,
 * 经本类 public isBound() 继承面调用)。
 */
abstract class BindableOnceData : BindableData() {
    private var boundOnce = false

    override fun bind(bindingId: String?) {
        // Ensures that we can't re-bind again after the first binding.
        if (boundOnce) {
            throw IllegalStateException()
        }
        super.bind(bindingId)
        boundOnce = true
    }

    /**
     * Checks if the instance is bound to anything.
     *
     * Java 期以 public override 放宽 protected(Java 同包子类访问面);Kotlin override
     * 同形放宽(protected → public)。
     */
    override fun isBound(): Boolean {
        return super.isBound()
    }
}
