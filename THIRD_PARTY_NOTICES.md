# License notices

HyperIsland is distributed as a combined work under the [GNU General Public License, version 3](LICENSE). The [MIT copyright and permission notice](LICENSE-MIT) applies to HyperIsland code previously distributed under MIT.

## HyperTweak three-island implementation

The code under `android/app/src/main/kotlin/io/github/hyperisland/xposed/hook/SystemUI/behavior/threeisland/` incorporates GPLv3 code by TakeKazeX and HyperTweak contributors. [HyperTweak source at commit a5eaeef65bf85b6be8956503be787b240edd44d6](https://github.com/TakeKazeX/HyperTweak/tree/a5eaeef65bf85b6be8956503be787b240edd44d6/app/src/main/kotlin/com/takekazex/hypertweak/hook/rules/systemui/island).

HyperIsland modified this code on 2026-12-05 to use its plugin loader, configuration, hook lifecycle and material handling. The port enables three-island scheduling with native circular side slots.

## HyperSpectrum

See the [HyperSpectrum notice](android/app/src/main/assets/HyperSpectrum-NOTICE.txt) and [Apache License 2.0](android/app/src/main/assets/HyperSpectrum-LICENSE.txt).
