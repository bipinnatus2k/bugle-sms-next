# R8 keep rules for the RCS Provider contract (shared by both APKs).
#
# The layout handshake reads the generated Stub's TRANSACTION_* fields reflectively, and the
# Parcelables cross the Binder boundary by name/creator. R8 must not rename, strip or
# merge anything in this runtime-wire package. Keep the whole (tiny) package rather than
# enumerating members: the AIDL surface grows by append only, and a missing entry here
# fails at bind time on obfuscated builds, not in the unit tests.
-keep class dev.bipinnatus.messaging.core.rcs.contract.** { *; }
-keepclassmembers class dev.bipinnatus.messaging.core.rcs.contract.** {
    public static final int TRANSACTION_*;
    public static ** CREATOR;
}
