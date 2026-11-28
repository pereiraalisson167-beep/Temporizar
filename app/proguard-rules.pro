# Regras extras do R8. As bibliotecas (Room, Compose) já trazem as suas.

# Mantém nomes de linha nos relatórios de erro.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Modelos gravados no banco: mantidos como estão.
-keep class br.com.temporizar.app.data.** { *; }
