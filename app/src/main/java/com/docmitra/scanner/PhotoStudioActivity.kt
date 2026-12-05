private fun fixStampOntoPaper() {
    val stamp = stampOverlay.currentStamp ?: return
    val doc = baseBitmap ?: return

    val viewW = ivTargetDoc.width.toFloat()
    val viewH = ivTargetDoc.height.toFloat()
    if (viewW <= 0f || viewH <= 0f) return

    val scale = min(viewW / doc.width.toFloat(), viewH / doc.height.toFloat())
    val dispW = doc.width * scale
    val dispH = doc.height * scale
    val offX = (viewW - dispW) / 2f
    val offY = (viewH - dispH) / 2f

    val left = (stampOverlay.posX - offX) / scale
    val top = (stampOverlay.posY - offY) / scale
    val w = (stamp.width * stampOverlay.scaleVal) / scale
    val h = (stamp.height * stampOverlay.scaleVal) / scale

    val merged = doc.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(merged)
    canvas.drawBitmap(
        stamp,
        null,
        RectF(left, top, left + w, top + h),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    )

    val baos = ByteArrayOutputStream()
    merged.compress(Bitmap.CompressFormat.JPEG, 92, baos)
    originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

    setLoadedBitmap(merged)
    stampOverlay.clear()
    stampSizeBar.visibility = View.GONE
    Toast.makeText(this, "Fixed onto paper!", Toast.LENGTH_SHORT).show()
}
