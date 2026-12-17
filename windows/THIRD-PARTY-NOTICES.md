# Third-party notices (Mero for Windows)

## Phosphor Icons

The icons in `Mero.App/Ui.Icons.cs` are from Phosphor Icons (https://phosphoricons.com,
`@phosphor-icons/core` 2.1.1), regular and fill weights, converted from their 256-unit
SVGs to path data on a 24-unit grid with every path command made absolute.

MIT License. Copyright (c) 2023 Phosphor Icons.

Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
of the Software, and to permit persons to whom the Software is furnished to do
so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Inter

The typeface files in `Mero.App/Assets/Fonts/` are Inter
(https://rsms.me/inter/), Copyright (c) 2016 The Inter Project Authors,
licensed under the SIL Open Font License 1.1
(https://openfontlicense.org). The full licence text ships with the upstream
release; add its `OFL.txt` next to the font files before publishing a build.

## yt-dlp

Not shipped with Mero. When YouTube refuses Mero's own request, the app fetches the official
`yt-dlp.exe` from https://github.com/yt-dlp/yt-dlp/releases and runs it as a separate program.
yt-dlp is released under the Unlicense; its Windows executable includes GPLv3+ components.
