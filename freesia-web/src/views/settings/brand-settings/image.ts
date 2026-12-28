// Decode SVG only as a passive image. Neither the markup nor its original URL is published.
export async function rasterize(file: File) {
  if (
    !['image/png', 'image/webp', 'image/svg+xml'].includes(file.type) ||
    file.size > 5 * 1024 * 1024
  )
    throw Error('image')
  const url = URL.createObjectURL(file)
  try {
    const image = new Image()
    image.src = url
    await image.decode()
    const { naturalWidth: w, naturalHeight: h } = image
    if (!w || !h || w * h > 32_000_000) throw Error('size')
    const canvas = document.createElement('canvas')
    const context = canvas.getContext('2d')
    if (!context) throw Error('canvas')
    for (
      let scale = Math.min(1, 2048 / Math.max(w, h));
      scale * Math.max(w, h) >= 1;
      scale *= 0.75
    ) {
      canvas.width = Math.max(1, Math.round(w * scale))
      canvas.height = Math.max(1, Math.round(h * scale))
      context.drawImage(image, 0, 0, canvas.width, canvas.height)
      const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'))
      if (!blob) throw Error('png')
      if (blob.size <= 512 * 1024) return canvas.toDataURL('image/png')
    }
    throw Error('size')
  } finally {
    URL.revokeObjectURL(url)
  }
}
