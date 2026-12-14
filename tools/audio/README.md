# 归于无名 · 音效工程

## 当前游戏音效

安装 Python、NumPy、SciPy，并将带 libvorbis 的 FFmpeg 加入 PATH。执行 `python tools/audio/synthesize_absolution.py`，脚本会重新生成游戏的五个 Ogg Vorbis，以及 `build/absolution/audio/` 下的单段 WAV 和组合预览 `Preview.wav`。输出为 48 kHz 单声道。原版 Apex 混音收在 [apex-original](apex-original/) 作为确定的风压素材，重做当前音效无需安装 Apex 或混响插件。

| 文件 | 施法时点 | 总长 | 主音 |
| --- | ---: | ---: | --- |
| edict | 0.00 秒 | 1.72 秒 | 琉璃刻印擦音、双泛音和短低音 |
| horizon | 0.70 秒 | 2.59 秒 | 暗日升起的低声部、不断抬升的气流 |
| gaze | 2.70 秒 | 2.60 秒 | 六个逐层展开的无字圣咏声部，以及两处远钟的反射 |
| sentence | 5.30 秒 | 2.10 秒 | 金白斩击、6.20 秒更重的内爆、6.90 秒急速卷吸、7.15 秒后的近静默 |
| silence | 7.40 秒 | 2.16 秒 | 最重的短瞬态风压和低频崩塌，快速抽空后留下远处铃音 |

圣咏以轻微失谐和缓慢音高变化叠合多条人声谐波，音色从闭口圆唇过渡到张口元音。钟铃以不完全成整数比的泛音共振发声，通过带限延迟形成稀疏的远处反射。各段按施法时序叠加，低频从 28 Hz 起逐渐衰减，柔和饱和为编码保留峰值余量。空隙由 `sentence` 内部的包络生成。

## 原版 Apex 工程

以下记录用于重建 `apex-original/` 中的旧版素材。

在 [Apex by DSK 1.0.0](https://github.com/dskmusic/apex-by-dsk/releases/tag/v1.0.0) 的预设浏览器中导入 [Axiom Breaker.apexbank](<Axiom Breaker.apexbank>)。搜索 `AB` 可试听和编辑 28 个音色，独立版也可使用。游戏只需要五个最终的 OGG 文件。

前 27 个音色都用 Apex 的 Noise 层发声，关闭 Sub、Body、Transient 和 Metal，Hit 为零。保留 Tail，在不同轨道上调节噪声的亮度、质感和运动速度。15 条分轨在剪辑时反放。只有终击的 `24 Final verdict` 启用低鼓的瞬态、鼓身和超低频层。各轨的工厂预设名、剪辑方向和速度见预设备注。重做分轨时保留种子，使用相同的音效触发模式。

## 听感与时序

- 刻印与星盘展开时，两股气流一前一后交叠。`07b Halo fragments` 的反放断续声跟着琉璃散开。
- 生物升空时，低处的风声逐渐收紧。`12 Falling sky` 和 `13 All at once` 同时淡出，在撕裂前让出短暂的空隙。
- `sentence` 从第一次撕裂连到第二次翻转。第一击后 900 毫秒，回卷的气流已经铺开。两次命中之间留有尾音。
- 最后一次闭合由 `silence` 单独触发。`24 Final verdict` 取自 Apex 的 Trailer Drums，在第 7.4 秒落下一记低鼓。鼓声使用 29 Hz 高通和 2750 Hz 低通。`20 Heaven falls` 反放并降速至原速的 10.1%，产生低沉的风压。`22b Fractured afterimage` 在余声里逐渐散开。

## 剪辑

分轨包的 `Tracks` 目录存放 Apex VST3 导出的 48 kHz、24 位立体声 WAV。文件名去掉扩展名后，加上 `AB ` 即为预设名。按 [cues.csv](cues.csv) 的每一行执行以下操作。

1. 若 `reverse` 为 1，先反放整条素材。随后剪掉开头 `trim_start_ms` 毫秒。
2. 将播放采样率设为 48000 × `speed` Hz，重采样回 48 kHz，保留前 `clip_ms` 毫秒。关闭保留音高的选项。
3. 依次应用 `highpass_hz` 和 `lowpass_hz` 指定的二阶滤波器。留空的滤波器跳过。
4. 按 `fade_in_ms` 和 `fade_out_ms` 做半正弦曲线淡入和淡出（FFmpeg 的 `hsin`），再调整 `gain_db`。按 `offset_ms` 在事件内放置。整套预览里的位置为 `timeline_ms`，等于 `cue_ms` 加 `offset_ms`。各轨直接叠加，关闭自动增益归一化。

下表的起点从施法开始计算，两次淡出的位置均从各自事件的起点计算。所有时间单位均为毫秒。

| 事件 | 起点 | 总长 | 混响前淡出 | 混响后增益 | 导出前淡出 |
| --- | ---: | ---: | ---: | ---: | ---: |
| edict | 0 | 1720 | 1480–1710 | +0.2 dB | 1390–1720 |
| horizon | 700 | 2590 | 2300–2590 | −0.2 dB | 2240–2590 |
| gaze | 2700 | 2600 | 2275–2370 | −0.95 dB | 2290–2540 |
| sentence | 5300 | 2100 | 1871–1963 | +1.1 dB | 1900–2040 |
| silence | 7400 | 2160 | 1920–2160 | −0.65 dB | 1690–2160 |

## 混响与游戏导出

1. 每个事件分别混音，按总长裁切或在末尾补静音。做第一次线性淡出，再通过 [Dragonfly Hall Reverb](https://michaelwillis.github.io/dragonfly-reverb/dragonfly-hall-manual.html) 3.2.10 处理。载入 [Sky Vault.vstpreset](<Sky Vault.vstpreset>)。预设使用 49 米空间、31 毫秒预延迟和 3.35 秒衰减。干声、早期反射与后期混响分别为 78%、18% 和 52%。混响低切 190 Hz，高切 8700 Hz。高频分频点为 5500 Hz，衰减时间为主混响的 0.5 倍。中间文件使用 32 位浮点 WAV。
2. 左右声道等比混合为单声道。总线只用 30 Hz 二阶高通去除超低频，保留气流和碎片的高频细节。
3. 应用表中的混响后增益。使用 FFmpeg 限幅器，幅度上限 0.67，启动 6 毫秒，释放 105 毫秒，关闭自动补偿增益并开启延迟补偿。按最后一列做线性淡出，导出 48 kHz 单声道 Ogg Vorbis，质量 8，文件名与事件同名。

模组资源目录为 `src/main/resources/assets/axiombreaker/sounds/`。`Preview.wav` 仅包含法术本身，篝火、天气和生物的声音由游戏按场景播放。
