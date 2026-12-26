<div align="center">
  <img src="src/main/resources/assets/flashbackexportextras/icon.png" width="128" alt="Totem Doll icon">
  <h1>Flashback Export Extras</h1>
  <p>
    Flashback Export Extras 是一个 Fabric 模组扩展，用于增强 Flashback 的 Minecraft 回放导出功能。
  </p>
</div>

[English](README.md) | 中文

## 功能简介

- 导出深度图。
- 导出包含颜色和 `Depth.Z` 通道的多层 OpenEXR。
- 可导出场景线性、S-Log3 或 ACEScct 颜色，用于 OpenEXR 后期处理。
- 在安装 HDR Mod 时可以导出带声音的 HDR10 或 S-Log3 视频。
- 可以用 GLB、USDA、JSON、JSX 和 Lua 格式导出摄像机路径，供 Blender、After Effects 与 Fusion 使用。

OpenEXR 输出主要用于 Blender、After Effects 等软件进行合成和后期处理。颜色、深度和摄像机路径按照相同的帧编号导出，便于逐帧匹配。

## 多层 EXR 与相机文件

选择「多层 OpenEXR 序列」和输出父目录。名称为 `home` 的序列会写入 `home/0000.exr`、`home/0001.exr` 等文件。每帧包含 `View Layer.Combined`（RGBA，16 位浮点）和 `View Layer.Depth.Z`（32 位浮点）。本模组分别采集颜色和深度，并仅对该任务关闭 SSAA。EXR 支持透视和正交投影，立方体和等距柱状全景请使用 Flashback 原生导出。

- 「导出透明背景」默认关闭，此时 Alpha 为 1。先在回放中关闭天空渲染才能启用。导出时将画面 RGB 视为已预乘 Alpha，SDR 从 sRGB 转成线性颜色，透明度保持线性。场景线性 HDR 跳过 SDR 转换。部分光影包会覆盖 Alpha，每个像素的单个 Z 值无法记录玻璃前后的所有表面。
- 「线性深度」表示沿相机视轴的深度，单位为方块。关闭后输出近处为 0、远处为 1 的归一化深度。Blender 可分别读取 Combined、Alpha 和 Depth。
- EXR 多帧并行编码，按帧号依次发布。每个任务根据分辨率、可用 CPU 线程和可用内存自动选择最多 8 个编码线程，无压缩模式最多使用 2 个线程。
- CPU 在途帧预算为 256 MiB，最多 10 帧。编码工作区单独估算，由导出窗口中的**编码内存**设置，默认为扣除帧预算后可用内存的 50%，无法读取可用内存时按 512 MiB 计算。窗口会显示对应的线程数。高分辨率下单帧或单线程可能超过预算。GPU 资源另计。
- 可在 `config/flashbackexportextras.json` 中设置 `"exrMaxThreads": 0` 自动选择线程数。设为 `1` 可回退到单线程，设为 `2`～`8` 可限制最大并行度，仍受资源预算约束。
- 每个 EXR 任务开始时预留序列目录。如果 `home/` 已存在，后续任务依次使用 `home_2/`、`home_3/` 等目录。相机文件位于同级目录，使用最终序列名称，例如 `home_2.glb`，也可选择 `.usda`、`.json`、`.jsx` 或 `.lua`。同名相机文件也会自动追加序号。

## HDR 颜色与视频

HDR 模式需要安装 HDR Mod 并启用 HDR。HDR 视频还需要 `PATH` 中有 FFmpeg。请选择单视角视频，关闭原生深度图和 SSAA。

| 位深 | 编码器 |
| --- | --- |
| 8 | Flashback 自带的导出器，无法使用 HDR 选项。 |
| 10 | 软件 H.265、H.264、AV1 和 VP9，ProRes 4444，H.265 或 AV1 的 NVENC 和 AMF，VideoToolbox H.265。 |
| 12 | 软件 H.265 (libx265)、VP9 和 AV1 (libaom)。 |
| 14、16 | MKV 容器中的无损 FFV1，与所选编解码器无关。文件非常大。 |

- 10-bit 是唯一支持硬件编码的 HDR 位深，也是 HDR10 播放器所需的位深。OpenEXR 颜色固定为 16-bit 浮点。
- 编码由已安装的 FFmpeg 完成。如果 Flashback 仅列出 libkvazaar 或 libopenh264 等 8-bit 软件编码器，则会改用对应的完整位深编码器 (libx265、libx264)。导出窗口会显示实际使用的编码器。
- **S-Log3** 使用 BT.2020 色域，SDR 白色对应 90% 场景白。视频文件没有 S-Log3 标记，请在剪辑软件中将输入色彩空间设为 S-Log3 / BT.2020。
- OpenEXR 颜色可选 SDR、场景线性 Rec.709、S-Log3 (BT.2020) 或 ACEScct (AP1)。对数编码始终不透明。
- 声音遵循 Flashback 的录制音频选项。如果容器不支持所选音频编解码器，则改用 AAC。
- HDR 视频无法保存为 AVI，MOV 无法存储 VP9 或 AV1。MKV 支持所有编码。
- Minecraft 26.1 不支持 S-Log3 视频。
- **HDR10 亮度**：SDR 白色对应**纸白亮度** (默认 203 nits)，高光在**峰值亮度**处截断。导出期间，HDR Mod 会将这两个值提供给光影包。较新的 FFmpeg 还会将峰值写入 HDR10 显示元数据。

### 码率控制

HDR 视频有独立的码率控制，名称与 OBS 一致。每个编码器会记住各自的设置。标准 8-bit 视频仍使用 Flashback 的码率设置。

| 模式 | 设置 | 适用场景 |
| --- | --- | --- |
| 恒定码率 (CBR) | 码率 | 文件大小可预测 |
| 恒定 QP (CQP)，软件编码器为 CRF | 质量 | 剪辑和存档 |
| 可变码率 (VBR) | 码率、最大码率 | 控制文件大小，画质优于 CBR |
| 目标质量可变码率 (CQVBR) | 质量、最大码率 | 上传 |
| 无损 | 无 | 仅 H.265、H.264 和 VP9。颜色仍为 4:2:0。 |

ProRes 仅支持码率，0 表示标准 ProRes 4444 码率。VideoToolbox 仅支持 VBR。SVT-AV1 最高 100 Mbps，且 VBR 没有最大码率。libaom 仅支持 CBR 和 CRF。最大码率是平均值，个别时刻可能超出。

各编码器的质量数值含义不同。同一列的画质大致相同：

| 编码器 | 接近无损 | 高 (默认) | 中 | 小文件 |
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

使用 medium 预设，在类似 Minecraft 场景的 1080p60 HDR10 画面上，通过匹配 VMAF 和 XPSNR 测得。~ 表示未实测硬件的估计值。AMF 目标质量方向相反：51 为最佳。

## 对原版模组的改动

除新增功能外，本分支还修改了 [RethinkQAQ 原版模组](https://github.com/RethinkQAQ/FlashbackExportExtras)的部分行为：

- **Linux 上的 EXR 内存检查**：文件缓存占用的内存计为可用内存，因为 Linux 会按需释放。原版只计算完全未使用的内存，可能导致编码线程过少或拒绝导出。
- **EXR 编码内存**：编码可用的内存比例为导出选项，默认 50%。原版固定为 25%，上限 1 GiB，往往只能使用一两个编码线程。
- **HDR10 亮度**：SDR 白色以 203 nits 导出。原版将其置于峰值亮度。
- **HDR 状态**：实时读取 HDR Mod 的开关设置。原版仅在启动时读取一次。
- **Minecraft 1.21.x 的 HDR10**：截断负颜色值，避免产生损坏的像素。
- **导出错误**：EXR、HDR 或相机路径导出失败时显示提示，不再使游戏崩溃。
- **Vulkan 上的最后一帧 EXR**：在 Minecraft 26.2 和 26.3 上，原版 1.2.2 会在最后一帧等待两分钟后失败。此问题已修复。
- **导出窗口**：滚动选项时，开始导出和加入队列按钮始终可见。

## Flashback 依赖

- Minecraft 1.21–1.21.11：Flashback 0.39.10 或更新的 0.39.x 版本。
- Minecraft 26.1–26.2：Flashback 0.43.6 或更新的 0.43.x 版本。
- Minecraft 26.3 和 26.4 分别使用对应的 Flashback 0.50.x 发布包，最低版本为 0.50.0。

请安装与 Minecraft 版本对应的 Flashback 文件。更早的 Flashback 版本不再受支持。

## Minecraft 26.3 和 26.4

两个版本都通过 RenderPearl 在 OpenGL 和 Vulkan 上回读 GPU 数据，支持 SDR 多层 EXR、透明背景、深度和相机路径。安装并启用兼容的 HDR Mod 后可使用 HDR 模式。26.4 的 HDR Mod 目前为测试版 (3.3.0-beta.1)。HDR 不可用时，当前任务会将 HDR 视频切换为普通视频，将 HDR EXR 颜色切换为 SDR，并保留已保存的偏好设置。

### 开发验证

使用项目的 Gradle Wrapper（9.8.0）和 JDK 25。Loom 1.19.7 使用 Java 25 构建 26.x，使用 Java 21 构建 1.21.x。执行 `./gradlew build` 可以构建并测试全部十个目标。

在有图形设备的机器上执行以下命令，两个新版本的客户端会分别在隔离目录中启动。将 `OPENGL` 换为 `VULKAN` 可测试 Vulkan。追加 `-PsmokeBare` 可在未加载 Iris、Sodium 和 HDR Mod 的情况下测试。

```sh
./gradlew :26.3:runClient :26.4:runClient -PsmokeApi=OPENGL --no-parallel --no-configuration-cache
```

客户端会检查 Flashback 类加载，在清除前采集合成深度数据，核对多个缓冲区的回读结果后退出。除非未加载 HDR Mod，否则还会检查 HDR 转换着色器。可从 `FEE_SMOKE` 日志确认实际使用的图形后端。回放导出、光影包、相机对齐和合成效果仍需手动验证。
