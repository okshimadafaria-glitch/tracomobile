package app.traco.ui.canvas

import android.graphics.Matrix
import app.traco.core.ink.Box
import app.traco.render.Camera
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Câmera sobre o documento inteiro (páginas empilhadas): tela = doc × scale + (tx, ty).
 *
 * Projetada para sensação estilo GoodNotes / Notability:
 *  - Zoom de pinça + translação resolvidos numa única transformação afim (sem deriva do ponto focal).
 *  - Margens confortáveis quando ampliado, permitindo trazer as bordas direita e inferior da folha
 *    para o centro da tela e apoiar a palma com conforto.
 *  - Preserva o nível de zoom ao entrar/sair da tela cheia ou redimensionar janelas.
 */
class Viewport {
    var scale = 1f; private set
    var tx = 0f; private set
    var ty = 0f; private set
    var viewW = 0; private set
    var viewH = 0; private set
    private var docW = 2100f
    private var docH = 2970f
    var fitScale = 1f; private set

    private val pt = FloatArray(2)

    val hasSize get() = viewW > 0 && viewH > 0

    val zoomPercent: Int
        get() = if (fitScale > 0f) ((scale / fitScale) * 100f).roundToInt().coerceIn(10, 1200) else 100

    val isFittedWidth: Boolean
        get() = abs(scale - fitScale) <= fitScale * 0.025f

    /** Atualiza o tamanho da view preservando a razão de zoom e o ponto central se já inicializada. */
    fun setViewSize(w: Int, h: Int, preserveZoom: Boolean = false) {
        if (w <= 0 || h <= 0) return
        val prevHas = hasSize
        val prevCenterDocX = if (prevHas) (viewW * 0.5f - tx) / scale else docW * 0.5f
        val prevTopDocY = if (prevHas) (-ty) / scale else 0f
        val prevRatio = if (prevHas && fitScale > 0f) scale / fitScale else 1f

        viewW = w; viewH = h
        fitScale = (viewW * 0.94f / docW).coerceAtLeast(0.05f)

        if (preserveZoom && prevHas) {
            scale = (fitScale * prevRatio).coerceIn(fitScale * 0.35f, fitScale * 12f)
            tx = viewW * 0.5f - prevCenterDocX * scale
            ty = -prevTopDocY * scale
            clamp()
        }
    }

    fun setDoc(w: Float, h: Float) {
        docW = w.coerceAtLeast(1f)
        docH = h.coerceAtLeast(1f)
        if (hasSize) {
            fitScale = (viewW * 0.94f / docW).coerceAtLeast(0.05f)
        }
    }

    /** Ajusta a largura do documento à tela, mantendo no topo a mesma posição vertical. */
    fun fitWidth(keepDocY: Float? = null) {
        if (!hasSize) return
        val topDocY = keepDocY ?: (-ty / scale)
        fitScale = (viewW * 0.94f / docW).coerceAtLeast(0.05f)
        scale = fitScale
        tx = (viewW - docW * scale) / 2f
        ty = -topDocY * scale
        clamp()
    }

    fun zoomAround(factor: Float, fx: Float, fy: Float) {
        zoomAndPan(factor, fx, fy, fx, fy)
    }

    /**
     * Aplica zoom e deslocamento do ponto focal simultaneamente numa única equação,
     * mantendo o ponto do documento sob os dedos cravado sem escorregar nas bordas.
     */
    fun zoomAndPan(factor: Float, prevFx: Float, prevFy: Float, newFx: Float, newFy: Float) {
        val minS = fitScale * 0.35f
        val maxS = fitScale * 12f
        val docX = (prevFx - tx) / scale
        val docY = (prevFy - ty) / scale
        val ns = (scale * factor).coerceIn(minS, maxS)
        scale = ns
        tx = newFx - docX * ns
        ty = newFy - docY * ns
        clamp()
    }

    /** Interpolação direta usada na animação suave de duplo-toque / botão 100%. */
    fun setTransform(targetScale: Float, targetTx: Float, targetTy: Float) {
        scale = targetScale.coerceIn(fitScale * 0.35f, fitScale * 12f)
        tx = targetTx
        ty = targetTy
        clamp()
    }

    /** Retorna true se houve movimento efetivo (para encerrar a inércia nas bordas). */
    fun panBy(dx: Float, dy: Float): Boolean {
        val ox = tx; val oy = ty
        tx += dx; ty += dy
        clamp()
        return abs(ox - tx) > 0.01f || abs(oy - ty) > 0.01f
    }

    fun scrollToDocY(y: Float) {
        ty = -y * scale
        clamp()
    }

    private fun clamp() {
        if (!hasSize) return
        val dw = docW * scale
        val dh = docH * scale

        // Quando mais estreita que a tela, centraliza suavemente; quando ampliada, permite folga
        // lateral (35% da tela) para apoiar a mão ao escrever perto das margens da folha!
        if (dw <= viewW * 0.96f) {
            val slack = (viewW - dw) * 0.5f
            tx = tx.coerceIn(slack * 0.5f, viewW - dw - slack * 0.5f)
            if (dw <= viewW * 0.90f) tx = (viewW - dw) * 0.5f
        } else {
            val padX = viewW * 0.32f
            tx = tx.coerceIn(viewW - dw - padX, padX)
        }

        val topPad = viewH * 0.08f
        val bottomPad = viewH * 0.42f
        ty = if (dh + topPad <= viewH) {
            maxOf(20f, (viewH - dh) * 0.5f)
        } else {
            ty.coerceIn(viewH - dh - bottomPad, topPad)
        }
    }

    fun camera() = Camera(scale, tx, ty, viewW, viewH)

    /** Tela → documento (grava em [out] ou retorna novo par seguro). */
    fun toDoc(x: Float, y: Float, out: FloatArray = pt): FloatArray {
        out[0] = (x - tx) / scale
        out[1] = (y - ty) / scale
        return out
    }

    /** Matriz página → tela para uma página posicionada em [rect] (coordenadas do documento). */
    fun pageMatrix(rect: Box): Matrix = Matrix().apply {
        setTranslate(rect.left, rect.top)
        postScale(scale, scale)
        postTranslate(tx, ty)
    }

    fun visibleDoc(): Box = camera().visibleDoc()
}
