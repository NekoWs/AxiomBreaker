# Axiom Breaker 音效工程

## 当前游戏音效

六门法术使用本地 Stable Audio 3 Medium 生成的[分轨](stable-audio/)，目录包含历史版本。安装 Python、NumPy、SciPy，并将带 libvorbis 的 FFmpeg 加入 PATH。在仓库根目录运行以下命令即可离线重混。

```sh
python tools/audio/mix_starfire_abyss.py
python tools/audio/mix_tianlu.py
python tools/audio/mix_rift.py
python -B tools/audio/mix_grasp_v3.py
python -B tools/audio/mix_grasp_idle.py
```

脚本将 36 段直达声写入 `src/main/resources/assets/axiombreaker/sounds/`，38 段左右声部写入其下的 `vault/`，均为 48 kHz 单声道 Ogg Vorbis。模组运行时无需模型或混音工具。下表列出四门固定时序法术的试听文件。错界与掌界的声音随玩家动作触发。

| 法术 | 立体声试听 | 时长 | 主声触发刻 |
| --- | --- | ---: | --- |
| 焚星逆卷 | `build/starfire-audio/Starfire.wav` | 19.4 秒 | 0、110、204、274、328 |
| 深渊凝视 | `build/abyss-audio/Abyss.wav` | 19 秒 | 0、100、244 |
| 归于无名 | `build/tianlu-audio/Absolution.wav` | 9.6 秒 | 0、14、54、106、148 |
| 九重琉璃 | `build/tianlu-audio/NinefoldGlass.wav` | 9.6 秒 | 0、14、54、106、148 |

[mixing.py](mixing.py) 按施法时刻叠加解码后的 Ogg，模拟正对阵心时的声像。监测总线用四倍过采样估算真峰值，检查静默区间与指定重击开始后 150 毫秒的平均能量。每层按自身最响的 50 毫秒设置电平，负速率表示反放。每段事件保留编排时的相对响度。游戏中的实际响度和方位取决于玩家位置、朝向和 OpenAL 设置。

## 焚星逆卷与深渊凝视

[mix_starfire_abyss.py](mix_starfire_abyss.py) 分别用 `starfire` 和 `abyss` 编排。段内时间从该段主声触发时算起。风柱、浪涌和泥沼的尾音会与下一段重叠。

- 焚星逆卷从砂石、点火和余烬起势。风柱逐渐加快左右交替，雷云中的三次对撞在 7.2、8.6、9.8 秒落下。星核吸入声在 13.45 秒收住，静默 0.25 秒。13.7 秒超新星爆发后，气流在 14.85 秒倒卷。16.4 秒第二道冲击波引出更长的低频，落下的星屑与开场余烬呼应。
- 深渊凝视的十次睁眼声对应 `InvertedSea.Watcher` 的出场刻和左右位置。4.4 至 5 秒所有声部静默。低吼随巨眼睁开，触手先收紧，再分两次下拽。水下能听见加速的双心音，16.7 秒裁决时心跳中止。18.25 秒最后一滴水落下。

## 归于无名与九重琉璃

| 文件名 | 起点 | 直达声时长 | 归于无名 | 九重琉璃（文件名前加 `glass_`） |
| --- | ---: | ---: | --- | --- |
| edict | 0.00 秒 | 1.72 秒 | 铜钟落下，金属泛音向外散开 | 碎晶起音，玻璃与拨弦向上滑奏 |
| horizon | 0.70 秒 | 2.59 秒 | 低锣和风声托起暗日 | 冰裂声反放，星盘泛音升起 |
| gaze | 2.70 秒 | 2.60 秒 | 三对羽翼每隔 0.205 秒展开，合唱分高低声部进入 | 八次间隔逐渐缩短的转动声，棱线压成一线 |
| sentence | 5.30 秒 | 2.10 秒 | 横斩、折翼内爆、暗核卷吸，第 7.15 秒截断混响 | 九次错时贯穿后晶片沿两侧飘散，逐渐归于静默 |
| silence | 7.40 秒 | 2.16 秒 | 雷声与低鼓落地，远钟呼应起手 | 低频快速下坠，伴随一次重击与疏落的晶体余韵 |

第 106 刻只触发一次 `sentence`。第 124 刻的第二击在该文件内偏移 0.90 秒，第 148 刻的终击独立触发。修改时可在 [mix_tianlu.py](mix_tianlu.py) 的 `absolution` 和 `ninefold` 中分别调节分轨。

「九重琉璃」由竖琴滑奏和晶体轻击起势。第 6 刻起，`basalt` 的低频摩擦声衬托石柱升起。`quarry` 在第 6、11.6、17.2 刻点出三组破土声，第 24 刻伴随首批碎石离地。

`glass_pass` 用连续的掠风承托琉璃泛音。`PASSES` 记录九次触点的时刻、左右位置和电平。第 121 至 131.1 刻，`glass_fragments` 在贯穿处叠入长短不同的碎裂声，第 124 刻另有一记低频。最后一次贯穿之后，碎晶和泛音错开向左右飘散，阵心风声随之淡出。

直达声与两侧混响于第 144.5 刻淡至静默，给第 148 刻终击留出 175 毫秒空隙。终击由重击分轨与从 112 Hz 滑落至 36 Hz 的低频叠成，左右各留一处轻微的余响，第 187 刻落下最后一声清音。

「归于无名」的三次命中各叠加一层下滑的低频与较轻的二次谐波。横斩由 96 Hz 落到 48 Hz，折翼由 85 Hz 落到 43 Hz，终击由 82 Hz 落到 35 Hz，尾音最长。脚本在 `render` 中调用 `impact_bass`，仅将这层声音混入阵心直达声，左右反射仍沿用原始分轨。

## 天律 · 错界

[mix_rift.py](mix_rift.py) 使用本机 Radeon RX 7800 XT 为错界生成的七条 Stable Audio 3 Medium 分轨。原始素材保存在 `stable-audio/rift_*.flac`，每条 FLAC 的 `prompt` 标签保存完整 ComfyUI 工作流、提示词及种子（2946831–2946837）。斩击还叠加了已有的 `cut`、`shockwave` 分轨，远处回响混入 `thunder`、`nova`、`quarry`。这些素材使用相同的本地模型生成。

| 游戏事件 | 时长 | 内容 | 游戏音量 |
| --- | ---: | --- | ---: |
| rift_pin | 0.52 秒 | 落笔时的晶体拨弦 | 0.94 |
| rift_tension | 3.00 秒（循环） | 音高随拉伸程度变化，循环端点做 300 毫秒等功率交叉淡化 | 0.18–0.63 |
| rift_snap | 0.28 秒 | 拉动准心时细丝绷断 | 0.70 |
| rift_cleave | 1.00 秒 | 刀锋瞬态、190 毫秒下滑低频、玻璃碎晶掠风 | 1.0 |
| rift_slide | 2.05 秒 | 早期版本使用的岩层落定声，保留给旧地图命令 | 施法时不播放 |
| rift_echo | 1.45 秒 | 开启地形破坏时与刀锋同步响起的远雷、岩石崩裂和回吸声 | 0.58 |

切断声叠加下滑低频。开关关闭时只保留落笔、拉伸、绷断和斩击。开启后，回响和斩击同时起音，声源位于前方约 22 格。脚本校验 Vorbis 解码后的真峰值和循环边界，再以 0.3 秒间隔叠加六次施法，检查混音余量。`--slide-only` 仅用于重制兼容旧地图的移位声。

## 天律 · 掌界

第三版掌界的 25 条 Stable Audio 3 Medium 分轨保存在 `stable-audio/grasp_*_v3.flac` 中。生成使用本地 ComfyUI，8 步 LCM/simple，CFG 1。每条 FLAC 均带有原始提示词、种子和工作流。种子 86122301–86122319 包含前期设计、抬升动作、投掷和主爆。补录的 86122401、02、03 分别提供空气声、倒吸和闪光主体，86122405 用于命中重击，86122407、08 构成转化时的低频和气流循环。

满蓄星闪以宽频空气声覆盖短促的低频脉冲，消去旧版的合成铃音。投掷先收压约 0.10 秒，再接重击和高速破空。命中后短时倒吸，14 刻后释放主爆和两侧回声。闪光尾音可在松手后继续播放。

`generate_grasp_v3.py --output <ComfyUI音频输出目录>` 可通过本地 8193 端口重新生成缺失的分轨，保留工作流元数据。`python -B tools/audio/mix_grasp_v3.py` 将其重混为当前游戏使用的 11 个 48 kHz 单声道 Vorbis 音效和两侧独立爆炸反射。提升及蓄能为循环声，其余为动作触发声。音爆后段收束并留有静默区，主爆时序由游戏控制。

## 天律 · 镇界

`generate_seal.py --output "D:\LocalAI\StableAudio3Medium\local\sounds"` 通过本地 Stable Audio 3 Medium（初版种子 `86123101–86123118`，重生成种子 `86123201–86123209`）生成 `stable-audio/seal_<cue>_<n>.flac`。`python -B tools/audio/mix_seal.py` 将选定分轨与既有本地 Stable Audio 3 Medium 分轨混为 10 个直达 Ogg Vorbis、2 个左右峡谷反射声源（`vault/seal_erupt_{left,right}.ogg`）和 11.2 秒真立体声四幕完整试听 `build/seal-audio/Seal.wav`。

| 游戏事件 | 时长 | 真峰值 | 内容 | 游戏音量 |
| --- | ---: | ---: | --- | ---: |
| seal_mark | 0.647 s | −5.19 dBTP | 锁点起笔晶体拨击与泛音 | 0.85 |
| seal_charge | 2.000 s | −18.89 dBTP | 双层等功率无缝循环青铜低鸣（接缝比 0.734） | 0.24–0.76 |
| seal_tier | 1.150 s | −8.31 dBTP | 法阵叠层钟鸣与满蓄波纹爆发 | 0.90–1.00 |
| seal_unfold | 0.747 s | −7.42 dBTP | 松手瞬间法阵向上极速展开与天穹星盘铺开 | 0.96 |
| seal_fall | 0.617 s | −7.18 dBTP | 坠天法阵高速俯冲的纯净空气呼啸 | 0.92 |
| seal_shatter | 0.547 s | −4.58 dBTP | 逐层击破空中法阵的清脆晶石爆裂（递增音高） | 0.90 |
| seal_impact | 0.747 s | −6.93 dBTP | 坠天法阵狠狠砸地（0.74 s 干净收干，为后续留出真空） | 0.96 |
| seal_quake | 0.797 s | −4.81 dBTP | 大地内伤震颤隆起 + 倒吸真空 + 爆前 32 ms 绝对死寂 | 0.96 |
| seal_erupt | 6.200 s | −3.71 dBTP | 地心大爆发：0 ms 核爆瞬态、`118→26 Hz` 超低频与巨钟 | 1.00 |
| vault/seal_erupt_left | 6.500 s | −8.00 dBTP | 左侧 42 格峡谷滚雷与气压余波 | 0.80 |
| vault/seal_erupt_right | 6.500 s | −9.57 dBTP | 右侧 42 格峡谷气压回流与远钟 | 0.80 |
| seal_collapse | 5.600 s | −7.81 dBTP | 山石崩裂倾泻与远雷 | 0.88 |

Neon 原生听审结论：四幕完整重混后对新事件及 11.2 s 真立体声 `Seal.wav`（峰值 **−1.75 dBTP**）逐一原生实听确认，全部通过——法阵向上展开无斩切感、连环破阵节奏递增利落、砸地与地底隆起后 32 ms 绝对真空死寂精准切入地心核爆，零削波、零声带伪影。

第四版主爆从本机 Stable Audio 3 Medium 新生成的 16 条备选分轨中选用五条。`stable-audio/grasp_blast_v4_*.flac` 保留能量压力波（86122512）、深低频冲击（86122532）、空间余响（86122523）、左右反射（86122525、86122524）。各分轨保持原速，以宽频压力瞬态和低频冲击起音，空间余响取开头和远端的衰减段，避开中间明显的二次滑音。直达声使用 5 毫秒前视限幅保留空间感和振幅起伏。`python -B tools/audio/mix_grasp_v3.py --blast-only` 可单独重混主爆和两个反射声。

解码后，星闪、发射、命中和主爆峰值依次为 −8.21、−8.30、−9.21、−5.77 dBTP。主爆前 200 毫秒及前 1 秒的平均电平分别比发射同期高 4.48 和 3.89 dB。离线检查覆盖 10 种物质量、48 种时序、3 种反射声组合，以及星闪尾音未结束时的 18 种整刻松手间隔。最高真峰值为 −1.74 dBTP。满蓄星闪与残余循环在 80 种相位下叠加的最高峰值为 −8.08 dBTP。

客户端用 `GraspShotTiming` 对齐迟到的施法事件。命中和主爆各自只触发一次声音和镜头冲击。即使世界时钟回拨，PD 先呈现冲击帧时也会同步触发，未呈现时由游戏时钟兜底。投掷到主爆的剩余时长不足 10 刻时，发射和命中增益调至 38%。不足 8 刻时，单独的命中重击和冲击帧并入主爆。主爆增益保持不变。

以下保留历史分轨的制作记录。

[synthesize_grasp.py](synthesize_grasp.py) 从本机 Radeon RX 7800 XT 独立生成的 17 条 Stable Audio 3 Medium 分轨构建七段直达声和两段爆炸反射。素材位于 `stable-audio/grasp_*.flac`，完整生成工作流保存在每条 FLAC 的 `prompt` 标签中。初版种子为 86120701–86120713，新增的完全脱离、质能转化、毁灭爆炸和发射分轨种子分别为 86122101–86122104，时长分别为 2.972、3.994、7.802 和 3.158 秒。

仓库中的分轨已按游戏的空间声源要求转为 48 kHz 单声道。用 ComfyUI 重新生成 44.1 kHz 立体声素材时，可用以下命令转换并保留工作流。每个声道取 44% 的振幅，给重采样预留峰值余量。

```sh
ffmpeg -i grasp_blast_core_00001.flac -map_metadata 0 -af "pan=mono|c0=0.44*c0+0.44*c1,aresample=48000" -sample_fmt s16 grasp_blast_core.flac
```

| 游戏事件 | 时长 | 声部 |
| --- | ---: | --- |
| grasp_lock | 0.65 秒 | 立方体切开的精准晶体裂响 |
| grasp_tremor | 0.35 秒 | 首次抬升的短促低频震动 |
| grasp_lift | 2.00 秒（循环） | 地块悬浮时的低频空间压力与回旋泛音 |
| grasp_sever | 2.20 秒 | 底面脱离地表时的空间断裂、低频冲击与晶体泛音 |
| grasp_ceiling | 0.80 秒 | 撞上空间屏障时的脆裂截停 |
| grasp_land | 1.50 秒 | 地块落定的结实冲击和冰蓝碎晶清音 |
| grasp_charge | 2.00 秒（循环） | 转化时持续的低频空间共鸣与气流 |
| grasp_idle | 4.00 秒（循环） | 暂停转化时从星核发出的低鸣 |
| grasp_ready | 0.86 秒 | 满蓄时短促宽频的白光绽放 |
| grasp_fire | 3.00 秒 | 能量球高速发射、切开空气的余音 |
| grasp_sonic | 0.70 秒 | 命中时音爆、空气吸入及内爆前收束 |
| grasp_blast | 7.40 秒 | 瞬间深层声压和持续扩散的能量与空间回声 |

两个 `vault/grasp_blast_*` 反射声位于爆心两侧各 78 格，使用不同延时、原声素材与频带，时长均为 7.40 秒。爆炸混音保留完整主声的峰值，并将反射适度衰减，为各事件叠加留出余量。

### 掌界星核悬停

暂停转化时，蓄力声用 350 毫秒过渡到星核低鸣，续按时用 260 毫秒过渡回蓄力声。两个循环共用镜头的缓动曲线，按等功率交叉淡化。在本机 Stable Audio 3 Medium 生成的四条 8 秒候选中，选用持续稳定的 `stable-audio/grasp_idle_field.flac`（86122602）及较柔和的 `stable-audio/grasp_idle_glow.flac`（86122604）。两条素材保留完整 ComfyUI 工作流。混音将稳定声场按四分之一和二分之一速度播放生成约 63 Hz 与 126 Hz 的低音层，并混入少量星核共鸣纹理，以余弦重叠制作循环。成品为 48 kHz 单声道，RMS 约 −30 dBFS。

通过本地 ComfyUI 8193 端口可重现四条备选素材，生成时将它们保存至独立目录。重复生成后可将选定的两条素材放入 `stable-audio/` 再混音。

```powershell
python -B tools/audio/generate_grasp_idle.py --output <ComfyUI音频输出目录> --destination <备选素材目录>
python -B tools/audio/mix_grasp_idle.py
```

## 空间与方位

[EdictAcoustics.kt](../../src/main/kotlin/work/nekow/axiombreaker/EdictAcoustics.kt) 在客户端收到每段主声后，沿听者到声源连线的垂直方向布置左右两个声源。焚星逆卷五段依次向两侧展开 21、34、20、32、41 格，深渊凝视三段为 28、24、31 格，两门天律五段为 18、28、23、26、36 格。位置在该段起音时确定，此后固定在世界中。反射声沿用主声的玩家音量分类、音高和衰减距离（掌界爆炸为 384 格，其余为 128 格），无需额外的服务端事件。

`vault` 为左右两侧生成不同的早期反射与分频衰减。低鼓的起音留在阵心。归于无名的圣咏在横斩后继续回荡，暗核收紧时所有声部在第 7.15 秒一起静下来。九重琉璃的反射更早、更亮，贯穿时的琉璃泛音按九次触点的时序在两侧起伏。两套终击的反射都在第 9.6 秒前收束。

## 素材来源

ComfyUI 使用 `stable_audio_3_medium.safetensors` 与 `t5gemma_b_b_ul2.safetensors`，采样器为 LCM，调度器为 simple，8 步，CFG 为 1。每条 FLAC 的 `prompt` 标签保留了原始工作流，包括正向提示词、种子和生成秒数。用 `ffprobe -v error -show_entries format_tags=prompt -of json tools/audio/stable-audio/choir.flac` 可查看圣咏的生成参数。

入选片段均从原始输出的开头截取，左右声道各乘 0.44 后相加，重采样至 48 kHz 并以 16 位 FLAC 保存。剪掉的尾部不参与混音。旧版合成脚本 [synthesize_absolution.py](synthesize_absolution.py)、[synthesize_starfire.py](synthesize_starfire.py)、[synthesize_abyss.py](synthesize_abyss.py) 仅将对照文件写入 `build/` 下各自的音频目录。

## 原版 Apex 工程

以下记录用于重建 `apex-original/` 中的旧版素材。

在 [Apex by DSK 1.0.0](https://github.com/dskmusic/apex-by-dsk/releases/tag/v1.0.0) 的预设浏览器中导入 [Axiom Breaker.apexbank](<Axiom Breaker.apexbank>)。搜索 `AB` 可试听和编辑 28 个音色，独立版也可使用。

前 27 个音色都用 Apex 的 Noise 层发声，关闭 Sub、Body、Transient 和 Metal，Hit 为零。保留 Tail，在不同轨道上调节噪声的亮度、质感和运动速度。15 条分轨在剪辑时反放。只有终击的 `24 Final verdict` 启用低鼓的瞬态、鼓身和超低频层。各轨的工厂预设名、剪辑方向和速度见预设备注。重做分轨时保留种子，使用相同的音效触发模式。

### 听感与时序

- 刻印与星盘展开时，两股气流一前一后交叠。`07b Halo fragments` 的反放断续声跟着琉璃散开。
- 生物升空时，低处的风声逐渐收紧。`12 Falling sky` 和 `13 All at once` 同时淡出，在撕裂前让出短暂的空隙。
- `sentence` 从第一次撕裂连到第二次翻转。第一击后 900 毫秒，回卷的气流已经铺开。两次命中之间留有尾音。
- 最后一次闭合由 `silence` 单独触发。`24 Final verdict` 取自 Apex 的 Trailer Drums，在第 7.4 秒落下一记低鼓。鼓声使用 29 Hz 高通和 2750 Hz 低通。`20 Heaven falls` 反放并降速至原速的 10.1%，产生低沉的风压。`22b Fractured afterimage` 在余声里逐渐散开。

### 剪辑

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

### 混响与游戏导出

1. 每个事件分别混音，按总长裁切或在末尾补静音。做第一次线性淡出，再通过 [Dragonfly Hall Reverb](https://michaelwillis.github.io/dragonfly-reverb/dragonfly-hall-manual.html) 3.2.10 处理。载入 [Sky Vault.vstpreset](<Sky Vault.vstpreset>)。预设使用 49 米空间、31 毫秒预延迟和 3.35 秒衰减。干声、早期反射与后期混响分别为 78%、18% 和 52%。混响低切 190 Hz，高切 8700 Hz。高频分频点为 5500 Hz，衰减时间为主混响的 0.5 倍。中间文件使用 32 位浮点 WAV。
2. 左右声道等比混合为单声道。总线只用 30 Hz 二阶高通去除超低频，保留气流和碎片的高频细节。
3. 应用表中的混响后增益。使用 FFmpeg 限幅器，幅度上限 0.67，启动 6 毫秒，释放 105 毫秒，关闭自动补偿增益并开启延迟补偿。按最后一列做线性淡出，导出 48 kHz 单声道 Ogg Vorbis，质量 8，文件名与事件同名。

还原旧版时，请将五个 Ogg 保存在 `apex-original/`。`Preview.wav` 仅包含法术本身，篝火、天气和生物的声音由游戏按场景播放。
