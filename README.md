# DreamDroid (Milestone 3)

Procreate Dreams-inspired 2D animation Android app built with Kotlin, Gradle, and SurfaceView.

## Milestone 3 Features (Multi-Track Timeline & Keyframe Animation)
- **Multi-Track Timeline**: Stack multiple Drawing Tracks and PNG/Image Tracks with draggable playhead scrubbing, clip drag-to-move, left/right clip trim handles, track visibility toggles, and clip delete/duplicate.
- **PNG / Image Import**: Import transparent PNGs or images from device storage onto their own timeline track.
- **Keyframe Animation**: Animate Move (X/Y), Scale, Rotation, and Opacity per clip with **Linear**, **Ease In**, **Ease Out**, and **Ease In-Out** cubic interpolation.
- **Direct Stage Transform Mode**: Drag clips directly on the Stage to position them; keyframes appear as amber diamonds (`◆`) on the timeline.
- **Full Milestone 1 & 2 Drawing Suite**: GPU-accelerated 2-finger Zoom/Pan/Rotate, 2-finger tap Undo, 3-finger tap Redo, Multi-Layer Panel (Blend Modes, Alpha Lock, Opacity, Reorder, Merge), 5 Brush Presets, Flood Fill, Eyedropper, and Onion Skinning.

## Build APK via GitHub Actions
1. Push/upload all files from `DreamDroid/` to your GitHub repository.
2. Open the **Actions** tab -> **Build DreamDroid Debug APK**.
3. Download **DreamDroid-Milestone3-Debug-APK** from Artifacts.
