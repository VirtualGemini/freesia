/** Use local coordinates, including translated virtual windows and scaled popovers. */
export function highlightBox(container: HTMLElement, item: HTMLElement) {
  const box = item.getBoundingClientRect()
  const origin = container.getBoundingClientRect()
  // Element Plus can mount a popup at scaleY(0); its layout is already valid.
  if (!origin.width || !origin.height) {
    return {
      width: `${item.offsetWidth}px`,
      height: `${item.offsetHeight}px`,
      x: `${item.offsetLeft}px`,
      y: `${item.offsetTop}px`
    }
  }
  const scaleX = scale(origin.width, container.offsetWidth)
  const scaleY = scale(origin.height, container.offsetHeight)
  return {
    width: `${box.width / scaleX}px`,
    height: `${box.height / scaleY}px`,
    x: `${(box.left - origin.left) / scaleX + container.scrollLeft - container.clientLeft}px`,
    y: `${(box.top - origin.top) / scaleY + container.scrollTop - container.clientTop}px`
  }
}

// offsetWidth/Height round to whole pixels. Don't distort fractional grid cells.
function scale(rendered: number, layout: number) {
  return layout && Math.round(rendered) !== layout ? rendered / layout : 1
}
