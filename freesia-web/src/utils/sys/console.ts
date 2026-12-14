// ANSI 转义码生成网站  https://patorjk.com/software/taag/#p=display&f=Big&t=ABB%0A
import { logText } from './logger'

const asciiArt = `
\x1b[32m${logText('welcome')}
\x1b[0m
\x1b[36m${logText('welcomeStar')}
\x1b[0m
\x1b[33mGitHub: https://github.com/VirtualGemini/freesia
\x1b[0m
`

console.log(asciiArt)
