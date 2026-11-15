# Regras do R8 para o build release.
# ML Kit e AndroidX já trazem as próprias regras (consumer rules); aqui só o que o app precisa.

# Mantém os nomes de linha nos relatórios de erro (stack traces legíveis).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
