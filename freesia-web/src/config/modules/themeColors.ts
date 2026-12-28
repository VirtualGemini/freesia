// Preset keys are saved preferences, not the currently rendered color.
export const freesiaViolet = '#A99CEB'
export const themePresets: Record<string, { light: string; dark: string }> = {
  [freesiaViolet]: { light: freesiaViolet, dark: '#C6C1FC' },
  '#5D87FF': { light: '#5D87FF', dark: '#9CB7FF' },
  '#B48DF3': { light: '#9653D3', dark: '#D6AAFF' },
  '#1D84FF': { light: '#1675E0', dark: '#7DBBFF' },
  '#60C041': { light: '#368529', dark: '#93DA77' },
  '#38C0FC': { light: '#087FAF', dark: '#79D5FF' },
  '#F9901F': { light: '#BE6209', dark: '#FFB860' },
  '#FF80C8': { light: '#CA408E', dark: '#FF9CD2' }
}

export function presetKey(seed: string) {
  // Earlier releases persisted the default swatch as its light HEX value.
  const key = seed.toUpperCase()
  return ['#E1D9FC', '#7656D6', '#9984E3'].includes(key) ? freesiaViolet : key
}

export function themeSwatch(seed: string) {
  const { light, dark } = themePresets[seed]
  return `linear-gradient(to top right, ${light} 50%, ${dark} 50%)`
}
