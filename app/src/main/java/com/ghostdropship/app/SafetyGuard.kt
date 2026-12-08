package com.ghostdropship.app

/**
 * Segunda línea de defensa (además del System Prompt): reglas locales que
 * detectan pantallas de pago y bloquean toques sobre botones de gasto.
 */
object SafetyGuard {

    private val STRONG_SCREEN = listOf(
        "cvv", "cvc", "número de tarjeta", "numero de tarjeta", "card number",
        "código de seguridad", "codigo de seguridad", "security code",
        "fecha de vencimiento", "fecha de caducidad", "expiry date", "expiration date"
    )

    private val WEAK_SCREEN = listOf(
        "método de pago", "metodo de pago", "payment method", "pagar ahora", "pay now",
        "realizar pedido", "place order", "confirmar pedido", "resumen del pedido",
        "order summary", "finalizar compra", "checkout"
    )

    private val FORBIDDEN_TAP = listOf(
        "pagar", "pay now", "buy now", "buy it", "comprar", "place order", "realizar pedido",
        "confirmar pedido", "confirmar compra", "finalizar compra", "checkout",
        "transferir", "enviar dinero", "send money", "reembols", "refund",
        "promocionar", "impulsar", "boost", "promote",
        "añadir tarjeta", "agregar tarjeta", "add card", "apple pay", "google pay", "paypal",
        "donar", "donate"
    )

    private val CARD_LIKE = Regex("^[\\d\\s-]{13,23}$")

    fun isPaymentScreen(snap: ScreenSnapshot): Boolean {
        val all = snap.nodes.joinToString("\n") { "${it.text} ${it.desc}" }.lowercase()
        if (STRONG_SCREEN.any { it in all }) return true
        return WEAK_SCREEN.count { it in all } >= 3
    }

    /** Busca el nodo más pequeño bajo (x,y) y comprueba si su texto es un botón de gasto. */
    fun isForbiddenTap(snap: ScreenSnapshot, x: Float, y: Float): Boolean {
        val node = snap.nodes.filter { it.contains(x, y) }.minByOrNull { it.area } ?: return false
        val label = "${node.text} ${node.desc}".lowercase()
        return FORBIDDEN_TAP.any { it in label }
    }

    fun looksLikeCardData(text: String): Boolean = CARD_LIKE.matches(text.trim())
}
