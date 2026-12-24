# Third-Party Notices

## TensorFlow Lite

DropSauce uses `org.tensorflow:tensorflow-lite:2.16.1` for on-device panel detection.
TensorFlow Lite is copyright The TensorFlow Authors and distributed under the Apache License 2.0.
The full license text is in [THIRD_PARTY_LICENSES/Apache-2.0.txt](THIRD_PARTY_LICENSES/Apache-2.0.txt).

## Manga panel detection model

`app/src/main/assets/manga_panel_detector_int8.tflite` is the int8 Manga panel detector from
[leoxs22/manga-panel-detector-yolo26n](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n),
distributed under Apache-2.0. The model detects panels (class 0) and text balloons (class 1).
Its training data includes Manga109-s; see [Manga109](http://www.manga109.org/) for dataset terms.
This attribution discloses that training-data provenance. The source project notes potential
ambiguity about commercial use of Manga109-trained model weights, so review the dataset and model
terms before commercial distribution.

## Adapted Chika panel-detection source

The Android TFLite detector and shared panel ordering, planning, and decoding sources in
`app/src/main/kotlin/org/koitharu/kotatsu/reader/detection/` are adapted from
[batunii/chika](https://github.com/batunii/chika), copyright Chakra / Chalchitra Krida, and are
licensed under the Mozilla Public License 2.0. The MPL license text is included at
[THIRD_PARTY_LICENSES/MPL-2.0.txt](THIRD_PARTY_LICENSES/MPL-2.0.txt). These source files remain
available in this repository under the MPL-2.0; the rest of DropSauce is distributed under its
own license.

## Adapted Leaf Reader page-curl geometry and renderer

The cylindrical page-curl geometry and rendering approach in
`app/src/main/kotlin/org/koitharu/kotatsu/reader/ui/pager/PageCurlGeometry.kt`,
`app/src/main/kotlin/org/koitharu/kotatsu/reader/ui/pager/standard/PageCurlOverlayView.kt`,
and `app/src/main/kotlin/org/koitharu/kotatsu/reader/ui/pager/standard/PageCurlLayout.kt`
are adapted from [bclark/leaf-reader](https://github.com/bclark/leaf-reader), copyright Leaf Reader
contributors, and are licensed under the Mozilla Public License 2.0. The MPL license text is
included at [THIRD_PARTY_LICENSES/MPL-2.0.txt](THIRD_PARTY_LICENSES/MPL-2.0.txt). These source
files remain available in this repository under the MPL-2.0; the rest of DropSauce is distributed
under its own license.
