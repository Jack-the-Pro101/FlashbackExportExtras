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
- Export scene-linear HDR color for OpenEXR post-processing.
- Export HDR10 video when HDR Mod is installed.
- Export camera paths for Blender, After Effects, and Fusion in GLB, USDA, JSON, JSX, and Lua formats.

OpenEXR output is mainly intended for compositing and post-processing in Blender, After Effects, and other software. Color, depth, and camera path data are exported with matching frame numbers for per-frame alignment.

## Multilayer EXR and camera files

Choose **Multilayer OpenEXR** and a parent folder. A sequence named `home` writes `home/0000.exr`, `home/0001.exr` and so on. Each frame contains `View Layer.Combined` (RGBA, 16-bit float) and `View Layer.Depth.Z` (32-bit float). The EXR path captures color and depth separately and disables SSAA for that job. Use a perspective or orthographic view. Cube maps and equirectangular output require the native exporter.

- **Transparent background** defaults to off (alpha 1). Hide the replay sky to enable it. The exporter treats framebuffer RGB as associated with alpha. It converts SDR from sRGB to linear light, leaving coverage linear. Scene-linear HDR bypasses the SDR conversion. Shader packs can overwrite alpha. A single Z value cannot describe every surface behind glass.
- **Linear depth** gives axial camera depth in blocks. Disable it for normalized depth (near 0, far 1). In Blender use the multilayer image outputs for Combined, Alpha and Depth.
- EXR frames are encoded in parallel and published in order. Each job selects up to eight workers based on resolution, available processors and free physical memory. Uncompressed output uses at most two workers.
- The CPU frame budget is 256 MiB for up to ten frames. Encoder workspaces have a separate estimated budget of 25% of free physical memory after the frame allowance, capped at 1 GiB (512 MiB if unavailable). A single frame and worker may exceed these budgets at high resolutions. GPU resources are separate.
- In `config/flashbackexportextras.json`, `"exrMaxThreads": 0` enables automatic selection. Set it to `1` for single-threaded encoding or `2`–`8` to cap parallelism. Resource limits still apply.
- EXR sequence directories are reserved when each job starts. If `home/` already exists, the next job uses `home_2/`, `home_3/`, and so on. Camera files use the final output name as a sibling, for example `home_2.glb` (or `.usda`, `.json`, `.jsx`, `.lua`). Existing camera files also receive a numeric suffix.
- HDR10 uses an external FFmpeg with libx265. Choose a single-view video, disable native depth and SSAA. The HDR10 pipe exports video only.

## Flashback dependency

- Minecraft 1.21–1.21.11: Flashback 0.39.10 or a newer 0.39.x release.
- Minecraft 26.1–26.2: Flashback 0.43.6 or a newer 0.43.x release.
- Minecraft 26.3 and 26.4 each require their own Flashback 0.50.x build, starting at 0.50.0.

Install the Flashback file for your Minecraft version. Earlier Flashback versions are no longer supported.

## Minecraft 26.3 and 26.4

Both versions use RenderPearl for GPU readback on OpenGL and Vulkan. Both offer SDR multilayer EXR, transparent backgrounds, depth, and camera paths. On 26.3, install and enable a compatible HDR Mod to use scene-linear EXR or HDR10 video. The 26.4 build hides both HDR modes. When HDR is unavailable, saved HDR10 settings fall back to normal video and scene-linear EXR falls back to SDR for that job. The saved preferences are preserved.

### Developer checks

Use the Gradle wrapper (9.8.0) and JDK 25. Loom 1.19.7 builds the 26.x targets with Java 25 and the 1.21.x targets with Java 21. Run `./gradlew build` to build and test all ten targets.

On a machine with a graphics device, run the following to start both new clients in isolated test directories. Replace `OPENGL` with `VULKAN` to test Vulkan. Add `-PsmokeBare` to omit Iris, Sodium, and HDR Mod.

```sh
./gradlew :26.3:runClient :26.4:runClient -PsmokeApi=OPENGL --no-parallel --no-configuration-cache
```

Each client checks Flashback class loading, copies synthetic depth samples before clearing them, verifies the results across multiple staging buffers, and exits. The 26.3 check also exercises the two HDR conversion shaders. Check the actual backend in the `FEE_SMOKE` log line. Replay exports, shader packs, camera alignment, and visual compositing still need manual checks.
