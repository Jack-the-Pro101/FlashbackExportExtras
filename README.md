<div align="center">
  <img src="src/main/resources/assets/flashbackexportextras/icon.png" width="128" alt="Flashback Export Extras icon">
  <h1>Flashback Export Extras</h1>
  <p>
    Flashback Export Extras is a Fabric add-on that extends Flashback's Minecraft replay export features.
  </p>
</div>

English | [中文](README_zh.md)

## Features

- Export depth maps.
- Export multi-layer OpenEXR files containing color and `Depth.Z` channels.
- Export scene-linear, S-Log3 or ACEScct color for OpenEXR post-processing.
- Export HDR10 or S-Log3 video with sound when HDR Mod is installed.
- Export camera paths for Blender, After Effects, and Fusion in GLB, USDA, JSON, JSX, and Lua formats.

OpenEXR output is mainly intended for compositing and post-processing in Blender, After Effects, and other software. Color, depth, and camera path data are exported with matching frame numbers for per-frame alignment.

## Multilayer EXR and camera files

Choose **Multilayer OpenEXR** and a parent folder. A sequence named `home` writes `home/0000.exr`, `home/0001.exr` and so on. Each frame contains `View Layer.Combined` (RGBA, 16-bit float) and `View Layer.Depth.Z` (32-bit float). The EXR path captures color and depth separately and disables SSAA for that job. Use a perspective or orthographic view. Cube maps and equirectangular output require the native exporter.

- **Transparent background** defaults to off (alpha 1). Hide the replay sky to enable it. The exporter treats framebuffer RGB as associated with alpha. It converts SDR from sRGB to linear light, leaving coverage linear. Scene-linear HDR bypasses the SDR conversion. Shader packs can overwrite alpha. A single Z value cannot describe every surface behind glass.
- **Linear depth** gives axial camera depth in blocks. Disable it for normalized depth (near 0, far 1). In Blender use the multilayer image outputs for Combined, Alpha and Depth.
- EXR frames are encoded in parallel and published in order. Each job selects up to eight workers based on resolution, available processors and available memory. Uncompressed output uses at most two workers.
- The CPU frame budget is 256 MiB for up to ten frames. Encoder workspaces have a separate estimated budget, set by **Encoding memory** in the export window: 50% of the available memory after the frame allowance by default (512 MiB if the available memory is unknown). The window shows how many threads that gives. A single frame and worker may exceed these budgets at high resolutions. GPU resources are separate.
- In `config/flashbackexportextras.json`, `"exrMaxThreads": 0` enables automatic selection. Set it to `1` for single-threaded encoding or `2`–`8` to cap parallelism. Resource limits still apply.
- EXR sequence directories are reserved when each job starts. If `home/` already exists, the next job uses `home_2/`, `home_3/`, and so on. Camera files use the final output name as a sibling, for example `home_2.glb` (or `.usda`, `.json`, `.jsx`, `.lua`). Existing camera files also receive a numeric suffix.

## HDR color and video

HDR modes need HDR Mod with HDR enabled. HDR video also needs FFmpeg on the `PATH`. Choose a single-view video and disable native depth and SSAA.

| Bit depth | Encoders |
| --- | --- |
| 8 | Flashback's own exporter. HDR options are unavailable. |
| 10 | Software H.265, H.264, AV1 and VP9, ProRes 4444, NVENC and AMF for H.265 or AV1, VideoToolbox H.265. |
| 12 | Software H.265 (libx265), VP9 and AV1 (libaom). |
| 14, 16 | Lossless FFV1 in MKV, whichever codec is selected. Files are very large. |

- 10-bit is the only HDR depth with hardware encoding, and the one HDR10 players expect. OpenEXR color is always 16-bit float.
- The installed FFmpeg does the encoding. When Flashback only lists an 8-bit software encoder such as libkvazaar or libopenh264, its full-depth equivalent (libx265, libx264) is used. The export window names the encoder.
- **S-Log3** uses BT.2020 primaries and places SDR white at 90% scene white. Video files have no S-Log3 tag, so select S-Log3 / BT.2020 as the input color space in your editor.
- OpenEXR color can be SDR, scene-linear Rec.709, S-Log3 (BT.2020) or ACEScct (AP1). The log encodings are always opaque.
- Sound follows Flashback's **Record audio** options. If the container rejects the chosen audio codec, AAC is used.
- HDR video cannot be saved as AVI, and MOV cannot hold VP9 or AV1. MKV holds everything.
- S-Log3 video is unavailable on Minecraft 26.1.
- **HDR10 brightness**: SDR white is placed at **Paper White** (203 nits by default) and highlights clip at **Peak Brightness**. During the export, HDR Mod reports both values to shader packs. Recent FFmpeg versions also store the peak as HDR10 display metadata.

### Rate control

HDR video has its own rate control, named as in OBS. Each encoder remembers its own settings. Standard 8-bit video keeps Flashback's bitrate setting.

| Mode | Settings | Use it for |
| --- | --- | --- |
| Constant Bitrate (CBR) | Bitrate | A predictable file size |
| Constant QP (CQP), or CRF in software | Quality | Editing and archiving |
| Variable Bitrate (VBR) | Bitrate, maximum | A target file size with better quality than CBR |
| Variable Bitrate with Target Quality (CQVBR) | Quality, maximum | Uploads |
| Lossless | None | H.265, H.264 and VP9 only. Color is still 4:2:0. |

ProRes only has a bitrate, where 0 is the standard ProRes 4444 rate. VideoToolbox only has VBR. SVT-AV1 accepts at most 100 Mbps and has no VBR maximum. libaom only has CBR and CRF. The maximum is an average. Single seconds can exceed it.

Encoders count quality differently. Values in one column look about the same:

| Encoder | Near lossless | High (default) | Medium | Small file |
| --- | --- | --- | --- | --- |
| H.265 (libx265) | 7 | 12 | 16 | 20 |
| H.264 (libx264) | 11 | 15 | 19 | 23 |
| AV1 (libsvtav1) | 9 | 15 | 24 | 32 |
| AV1 (libaom) | 10 | 15 | 23 | 31 |
| VP9 (libvpx) | 13 | 20 | 29 | 37 |
| H.265 (NVENC), CQP | 14 | 18 | 22 | 26 |
| H.265 (NVENC), CQVBR | 14 | 19 | 24 | 29 |
| AV1 (NVENC), CQP | ~30 | ~45 | ~75 | ~110 |
| AV1 (NVENC), CQVBR | ~10 | ~15 | ~23 | ~31 |
| H.265 (AMF), CQP | ~14 | ~18 | ~22 | ~26 |
| AV1 (AMF), CQP | ~30 | ~45 | ~75 | ~110 |
| H.265, AV1 (AMF), CQVBR | ~38 | ~33 | ~28 | ~23 |

Measured at the medium preset on 1080p60 HDR10 footage of a Minecraft-like scene, by matching VMAF and XPSNR. ~ marks estimates for hardware that was not measured. AMF target quality counts the other way: 51 is the best.

## Changes to the original mod

Besides its added features, this fork changes some behavior of [RethinkQAQ's original mod](https://github.com/RethinkQAQ/FlashbackExportExtras):

- **EXR memory check on Linux**: memory used by the file cache counts as available, because Linux frees it on demand. The original counts only completely unused memory, so it can pick too few encoding workers or refuse an export.
- **EXR encoding memory**: the share of memory for encoding is an export option, 50% by default. The original always uses 25%, up to 1 GiB, which often leaves only one or two encoding threads.
- **HDR10 brightness**: SDR white is exported at 203 nits. The original places it at the peak brightness.
- **HDR status**: HDR Mod's on/off setting is read live. The original reads it once at startup.
- **HDR10 on Minecraft 1.21.x**: negative colors are clamped, because they could produce corrupt pixels.
- **Export errors**: a failed EXR, HDR or camera path export shows a message instead of crashing the game.
- **Last EXR frame on Vulkan**: on Minecraft 26.2 and 26.3, version 1.2.2 of the original waits two minutes for the last frame and then fails. This is fixed here.
- **Export window**: **Start Export** and **Add to Queue** stay visible while the options scroll.

## Flashback dependency

- Minecraft 1.21–1.21.11: Flashback 0.39.10 or a newer 0.39.x release.
- Minecraft 26.1–26.2: Flashback 0.43.6 or a newer 0.43.x release.
- Minecraft 26.3 and 26.4 each require their own Flashback 0.50.x build, starting at 0.50.0.

Install the Flashback file for your Minecraft version. Earlier Flashback versions are no longer supported.

## Minecraft 26.3 and 26.4

Both versions use RenderPearl for GPU readback on OpenGL and Vulkan. Both offer SDR multilayer EXR, transparent backgrounds, depth, and camera paths. Install and enable a compatible HDR Mod to use the HDR modes. On 26.4, HDR Mod is currently a beta release (3.3.0-beta.1). When HDR is unavailable, saved HDR video settings fall back to normal video and HDR EXR color falls back to SDR for that job. The saved preferences are preserved.

### Developer checks

Use the Gradle wrapper (9.8.0) and JDK 25. Loom 1.19.7 builds the 26.x targets with Java 25 and the 1.21.x targets with Java 21. Run `./gradlew build` to build and test all ten targets.

On a machine with a graphics device, run the following to start both new clients in isolated test directories. Replace `OPENGL` with `VULKAN` to test Vulkan. Add `-PsmokeBare` to omit Iris, Sodium, and HDR Mod.

```sh
./gradlew :26.3:runClient :26.4:runClient -PsmokeApi=OPENGL --no-parallel --no-configuration-cache
```

Each client checks Flashback class loading, copies synthetic depth samples before clearing them, verifies the results across multiple staging buffers, and exits. It also exercises the HDR conversion shaders unless HDR Mod is omitted. Check the actual backend in the `FEE_SMOKE` log line. Replay exports, shader packs, camera alignment, and visual compositing still need manual checks.
