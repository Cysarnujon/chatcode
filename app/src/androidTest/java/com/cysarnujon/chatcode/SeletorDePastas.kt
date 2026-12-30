package com.cysarnujon.chatcode

import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.util.regex.Pattern

/**
 * Acha uma pasta no seletor de pastas do Android. O emulador às vezes mostra "… isn't responding"
 * de outro app por cima: fecha esse aviso com "Wait" e continua. Se o seletor abriu em outro lugar, entra em Documentos.
 */
fun findFolderInPicker(device: UiDevice, name: String, timeoutMs: Long = 60_000): UiObject2 {
    val end = System.currentTimeMillis() + timeoutMs
    var triedDocuments = false
    while (System.currentTimeMillis() < end) {
        device.findObject(By.text(Pattern.compile("(?i).*isn.t responding.*|.*não está respondendo.*")))?.let {
            device.findObject(By.text(Pattern.compile("(?i)wait|aguardar")))?.click()
        }
        device.findObject(By.text(name))?.let { return it }
        if (!triedDocuments && end - System.currentTimeMillis() < timeoutMs / 3) {
            device.findObject(By.text(Pattern.compile("Documents|Documentos")))?.click()
            triedDocuments = true
        }
        Thread.sleep(500)
    }
    val shown = device.findObjects(By.textContains("")).mapNotNull { it.text }.filter { it.isNotBlank() }.take(30)
    throw AssertionError("o seletor não mostrou a pasta $name. Na tela: $shown")
}
