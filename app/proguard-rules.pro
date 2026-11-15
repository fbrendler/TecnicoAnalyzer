# Regras do R8 para o build release.
# ML Kit e AndroidX já trazem as próprias regras (consumer rules); aqui só o que o app precisa.

# ML Kit cria os "registrars" por reflexão (nome lido do manifesto). O R8 do AGP 9 remove o construtor vazio
# e a leitura de etiqueta, QR Code e texto deixa de funcionar ("Could not instantiate ...Registrar").
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.mlkit.**.*Registrar { <init>(); }

# Mantém os nomes de linha nos relatórios de erro (stack traces legíveis).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
