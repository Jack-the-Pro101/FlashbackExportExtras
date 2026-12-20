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
- 可导出场景线性 HDR 颜色，用于 OpenEXR 后期处理。
- 在安装 HDR mod 时可以导出 HDR10 视频。
- 可以用 GLB、USDA、JSON、JSX 和 Lua 格式导出摄像机路径，供 Blender、After Effects 与 Fusion 使用。

OpenEXR 输出主要用于 Blender、After Effects 等软件进行合成和后期处理。颜色、深度和摄像机路径按照相同的帧编号导出，便于逐帧匹配。

## 多层 EXR 与相机文件

选择「多层 OpenEXR 序列」和输出父目录。名称为 `home` 的序列会写入 `home/0000.exr`、`home/0001.exr` 等文件。每帧包含 `View Layer.Combined`（RGBA，16 位浮点）和 `View Layer.Depth.Z`（32 位浮点）。本模组分别采集颜色和深度，并仅对该任务关闭 SSAA。EXR 支持透视和正交投影，立方体和等距柱状全景请使用 Flashback 原生导出。

- 「导出透明背景」默认关闭，此时 Alpha 为 1。先在回放中关闭天空渲染才能启用。导出时将画面 RGB 视为已预乘 Alpha，SDR 从 sRGB 转成线性颜色，透明度保持线性。场景线性 HDR 跳过 SDR 转换。部分光影包会覆盖 Alpha，每个像素的单个 Z 值无法记录玻璃前后的所有表面。
- 「线性深度」表示沿相机视轴的深度，单位为方块。关闭后输出近处为 0、远处为 1 的归一化深度。Blender 可分别读取 Combined、Alpha 和 Depth。
- EXR 多帧并行编码，按帧号依次发布。每个任务根据分辨率、可用 CPU 线程和空闲物理内存自动选择最多 8 个编码线程，无压缩模式最多使用 2 个线程。
- CPU 在途帧预算为 256 MiB，最多 10 帧。编码工作区单独按扣除帧预算后空闲物理内存的 25% 估算，上限 1 GiB，无法读取时按 512 MiB 计算。高分辨率下单帧或单线程可能超过预算。GPU 资源另计。
- 可在 `config/flashbackexportextras.json` 中设置 `"exrMaxThreads": 0` 自动选择线程数。设为 `1` 可回退到单线程，设为 `2`～`8` 可限制最大并行度，仍受资源预算约束。
- 每个 EXR 任务开始时预留序列目录。如果 `home/` 已存在，后续任务依次使用 `home_2/`、`home_3/` 等目录。相机文件位于同级目录，使用最终序列名称，例如 `home_2.glb`，也可选择 `.usda`、`.json`、`.jsx` 或 `.lua`。同名相机文件也会自动追加序号。
- HDR10 需要支持 libx265 的外部 FFmpeg，仅输出视频画面。请选择单视角视频，关闭原生深度图和 SSAA。

## Flashback 依赖

- Minecraft 1.21–1.21.11：Flashback 0.39.10 或更新的 0.39.x 版本。
- Minecraft 26.1–26.2：Flashback 0.43.6 或更新的 0.43.x 版本。
- Minecraft 26.3 和 26.4 分别使用对应的 Flashback 0.50.x 发布包，最低版本为 0.50.0。

请安装与 Minecraft 版本对应的 Flashback 文件。更早的 Flashback 版本不再受支持。

## Minecraft 26.3 和 26.4

两个版本都通过 RenderPearl 在 OpenGL 和 Vulkan 上回读 GPU 数据，支持 SDR 多层 EXR、透明背景、深度和相机路径。26.3 安装并启用兼容的 HDR Mod 后，可使用场景线性 EXR 和 HDR10 视频。26.4 暂时隐藏两种 HDR 模式。HDR 不可用时，当前任务会将 HDR10 切换为普通视频，将场景线性 EXR 切换为 SDR，并保留已保存的偏好设置。

### 开发验证

使用项目的 Gradle Wrapper（9.8.0）和 JDK 25。Loom 1.19.7 使用 Java 25 构建 26.x，使用 Java 21 构建 1.21.x。执行 `./gradlew build` 可以构建并测试全部十个目标。

在有图形设备的机器上执行以下命令，两个新版本的客户端会分别在隔离目录中启动。将 `OPENGL` 换为 `VULKAN` 可测试 Vulkan。追加 `-PsmokeBare` 可在未加载 Iris、Sodium 和 HDR Mod 的情况下测试。

```sh
./gradlew :26.3:runClient :26.4:runClient -PsmokeApi=OPENGL --no-parallel --no-configuration-cache
```

客户端会检查 Flashback 类加载，在清除前采集合成深度数据，核对多个缓冲区的回读结果后退出。26.3 还会检查两种 HDR 转换着色器。可从 `FEE_SMOKE` 日志确认实际使用的图形后端。回放导出、光影包、相机对齐和合成效果仍需手动验证。
