# Three.js 0.186.1

Vendored from the existing local `three@0.186.1` package, upstream https://github.com/mrdoob/three.js (MIT; see LICENSE).

`three.module.js` and `three.core.js` are unchanged build files. `OrbitControls.js` is the upstream addon with only its bare `three` import changed to `./three.module.js` for native same-origin ES modules without an inline import map. Only the 3D preview dynamically imports these files.
