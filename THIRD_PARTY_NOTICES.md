# Third-party notices

## Shu Ding — Liquid Glass reference model

The Android `SDF_SCALE_LENS` model is a clean AGSL reimplementation calibrated against the rounded-rectangle SDF and coordinate scale mapping in `shuding/liquid-glass/liquid-glass.js`. No JavaScript runtime code is included in the Android engine. The unmodified reference is loaded by the visual fixture in `reference/liquid-glass.js.fixture.html`.

Source: https://github.com/shuding/liquid-glass

MIT License

Copyright (c) 2025 Shu Ding

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Kyant — Shapes (continuous-curvature rounded rectangle)

`android-core/.../core/geometry/G2RoundedRectangle.kt` uses the Apache-2.0
continuous-curvature corner control-point construction from Kyant0/Shapes
1.2.1, commit `ad83e4ad9ca6219cb0091fdc75d9b349865bf12b`. The Android `Path`
wrapper and the SDF coordinate packing are NewHu adaptations. The complete
Apache-2.0 license and upstream copyright line are in
`licenses/Apache-2.0-Kyant0-Shapes.txt`.

## Liquid glass WebGL visual reference

The visual and optical reference is martin65536/liquid-glass-webgl commit
`0b90f9fc1cea8c7e59825f9aff1cbb96674b5b80`. That exact checkout declares
AGPL-3.0 in its `LICENSE` and package metadata; its README and GitHub repository
metadata say Apache-2.0. NewHu does not include its source files. The new AGSL
path is an independent Android implementation of the published optical
operations and is tested against the pinned project as a black-box reference.
Do not replace this notice based only on the upstream README badge.
