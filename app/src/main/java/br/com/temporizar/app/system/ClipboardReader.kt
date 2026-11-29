package br.com.temporizar.app.system

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import br.com.temporizar.app.TAG
import br.com.temporizar.app.domain.MAX_SNIPPET

/**
 * Texto copiado, para o botão "+ Colar".
 *
 * O Android só entrega a área de transferência para a janela que está em foco, e do Android 12 em
 * diante avisa o usuário sempre que um app lê o conteúdo. Por isso o conteúdo só é lido quando a
 * área de transferência mudou (a descrição, que não gera aviso, traz a hora da cópia) e nunca é
 * lido se o app que copiou marcou o texto como sensível (senhas, por exemplo).
 *
 * Usado só na thread principal.
 */
class ClipboardReader(private val context: Context) {

    private var lastStamp = Long.MIN_VALUE
    private var lastText: String? = null

    /** Último trecho colado: não é oferecido de novo. */
    var lastPasted: String? = null

    /** Texto copiado agora, se houver e se ainda não foi colado. Chamar só com a janela em foco. */
    fun offer(): String? = current()?.takeIf { it != lastPasted }

    private fun current(): String? {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
        return try {
            if (!manager.hasPrimaryClip()) return null
            val description = manager.primaryClipDescription ?: return null
            if (isSensitive(description)) return null
            val stamp = description.timestamp
            if (stamp != lastStamp || lastText == null) {
                val clip = manager.primaryClip
                lastText = clip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(context)
                    ?.toString()
                    ?.trim()
                    ?.take(MAX_SNIPPET)
                    ?.ifEmpty { null }
                lastStamp = stamp
            }
            lastText
        } catch (e: Exception) {
            // Sem foco o Android nega a leitura; não é falha do app.
            Log.w(TAG, "Área de transferência indisponível agora", e)
            null
        }
    }

    private fun isSensitive(description: ClipDescription): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
}
