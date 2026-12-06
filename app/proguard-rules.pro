# Keep names readable in stack traces written to LOG.TXT (renaming BouncyCastle saved ~0 KB, 0.8.3)
-keepattributes SourceFile,LineNumberTable
-dontobfuscate

# TlsProbe looks cipher-suite names up by reflection
-keepclassmembers class com.github.akabilih.ncupload.bc.tls.CipherSuite {
    public static final int *;
}

# BouncyCastle references optional JDK APIs (JNDI, java.util.logging handlers, newer JDK classes)
# that are never reached through the low-level TLS API we use.
-dontwarn com.github.akabilih.ncupload.bc.**
-dontwarn javax.naming.**
