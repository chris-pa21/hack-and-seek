/**
 * Copies text to the clipboard and resolves to true if it worked.
 *
 * navigator.clipboard only exists in secure contexts (HTTPS or localhost).
 * The platform is often served over plain HTTP from a server's IP address,
 * where it is undefined, so this falls back to selecting the text in a hidden
 * textarea and running the older execCommand('copy'), which browsers still
 * support there.
 */
export async function copyText(text) {
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      // permission denied or similar: try the fallback below
    }
  }

  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  let copied = false
  try {
    copied = document.execCommand('copy')
  } catch {
    copied = false
  }
  document.body.removeChild(area)
  return copied
}
