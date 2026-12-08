package dev.bipinnatus.messaging.core.data.di

import javax.inject.Qualifier

/** Scope for the inbound-RCS event pump coroutines. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RcsInboundScope
