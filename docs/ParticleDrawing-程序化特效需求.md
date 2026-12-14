# ParticleDrawing 程序化几何与粒子动画需求

**提交方**　AxiomBreaker（天律「归于无名」）　　**面向**　ParticleDrawing API、客户端渲染与测试维护者  
**对照版本**　PD 1.0.37-ALPHA · Minecraft 26.3 · NeoForge 26.3.0.101 · Kotlin 2.4.10 · JDK 25  
**状态**　2026-12-13 需求提案。文中以「现有」标出的符号可在基线源码查到。全部 Kotlin 代码块共同构成一份建议接口及调用样例，尚未在 PD 发布。类型名和包名可调整，重点是行为与验收结果。

## 1. 希望 PD 解决的问题

类似日蚀、法阵、龙翼和空间裂缝的动画，作者希望只写形状、运动和美术参数。现在为了把同一个动态曲面画成连续面片或离散方粒，模组还要维护顶点提交、相机坐标转换、视角采样、深度筛选、混合管线和渲染生命周期。其他法术会重复这些工作。

**第一期建议以迁移 AxiomBreaker 的日蚀为完成标志。** 作者提交一次动态表面描述，在两次施法中分别选择实体和方粒输出。暗面能遮住背后的流光，细亮边连续可读，独立光尘从边缘飘出。接入方无需使用 `VertexConsumer`、注册渲染管线或每帧同步点坐标。现有 `ParticleRecipe` 继续播放传送和外围粒子。

| 编号 | 优先级 | 希望交付的能力 | 可独立验证的结果 | 依赖 |
|---|---|---|---|---|
| R1 | P0 | 客户端逐帧点批次、时钟和销毁 | 5,000 个直接计算的方粒随分数刻运动，零逐帧网络包 | 基础资源计数 |
| R2 | P0 | 动态三角形、四边形、变宽线、参数曲面 | 保留渐变、局部变换、遮挡和双面绘制 | R1 帧上下文 |
| R3 | P0 | 视角投影网格、固定平面网格和独立点混绘 | 同一日蚀可切换风格，暗面不漏光 | R1、R2、R7 基础材质 |
| R4 | P1 | 稳定表面样本、附着、脱离和继承速度 | 运动中的琉璃仅边缘碎裂，碎片能独立存活 | R2、现有粒子模拟 |
| R5 | P1 | 任意路径、变宽带、逐段显现和沿边采样 | 低视角法阵不断笔，日冕尾部闭合无平切 | R1、R2 |
| R6 | P1 | 场景层级、标记、与配方共用时钟 | 106、124、148 刻动作跨层对齐，跳帧不重复发射 | R1、现有动画系统 |
| R7 | P0 基础 / P2 扩展 | 材质、混合、深度与后端能力查询 | 辉光不写深度，像素版可禁用泛光 | 现有材质与平台渲染器 |
| R8 | P2 | 已加载地形快照、足迹与曲线贴地 | 冲击波和浮石避让半砖、楼梯及坡面 | 独立可做 |
| R9 | P0 保护 / P2 优化 | 预算、诊断、自动细节层次（LOD） | 小预算下先减少装饰，同屏多个实例有界退化 | 接入现有预算体系 |

**边界。** AxiomBreaker 保留日蚀轮廓、九叶翻卷算法、配色、声音、锁定、禁锢、传送、伤害和地形抬升策略。PD 提供通用数据和渲染能力。首期只需本地客户端 API，允许由调用方已有的包启动。命令语法、编辑器节点、可序列化几何、新着色语言和协议升级均可另行评估。任何网络入口只能选择已注册效果及经过校验的数据，不能传输可执行 Kotlin 回调。

## 2. 真实项目基线

### 2.1 已经交给 PD 的工作

`Omens.kt` 的 `layer` 把种子数同时设为 `rate` 和 `maxAlive`，`play` 调用 `ParticleSources.start(level, recipe, anchor, true)`。最后一个参数表示一次性发射，默认执行模式为 STANDARD。普通版和像素版共用一套阶段，后者主要采用发光方粒。下表统计的是一场完整演出中实际启动的配方。

| 时刻或事件 | PD 配方 | 普通版 / 像素版启动次数 |
|---|---|---|
| 施法开始 | runners、motes、invocation | 3 / 3 |
| 第 14 刻 | procession、aperture、ignition | 3 / 3 |
| 第 54 刻 | halo、仅像素版启用的 radiance | 1 / 2 |
| 每个真正开始扫描的目标 | scan、cage | 2 / 2 |
| 每个有实体到达的游戏刻 | afterflash、echo | 2 / 2，同刻多实体合并 |
| 第 106、124 刻 | seams、arc | 两刻合计 2 / 2 |
| 第 148 刻 | lastLight、corona、hush、returnToSky | 4 / 4 |

若 S 个实体被扫描，B 个不同游戏刻发生有效到达，普通版启动 `13 + 2S + 2B` 次，像素版启动 `14 + 2S + 2B` 次。像素版声明的累计出生样本为 `7,923 + 252S + 200B`。例如 S = B = 5 时为 34 次、10,183 个样本。出生样本、峰值存活数、每帧提交点数和实际绘制调用次数是四种不同指标。

### 2.2 仍由模组维护的工作

以下路径相对于 AxiomBreaker 的 `src/main/kotlin/work/nekow/axiombreaker/`。行号对应本次交接快照，函数名供后续检索。接收方仅凭本文件中的尺寸、公式和验收数据即可搭建简化场景。

| 文件和入口 | 当前做法与实际问题 | 需求 |
|---|---|---|
| `Apparition.kt:36–76,104–163`，submit、draw | 管理场景、两条自发光管线、延迟提交时的相机快照、坐标栈和清理 | R1、R2、R6、R7 |
| `StoneMesh.kt:16–93`，SpellMesh、glow | 拼面片、尖刺、变宽线和渐变辉光，手填顶点属性 | R2、R7 |
| `PixelCloud.kt:12–155,156–256`，project、triangle、seed、grain、flush | 视角基底、栅格化、最近深度、细线兜底、直接方粒、复用缓冲 | R1、R3、R9 |
| `SolarEclipse.kt:11–131,153–334`，disc、prominences、streams、light | 同一日蚀需要暗面、暖色光环、冷色翻卷、独立飞散的粒点和两种输出风格 | R1–R7 |
| `Rupture.kt:84–135,189–284,344–382`，fault、iris、afterimage | 双曲边裂口、九片翻转琉璃、表面粒流和 128 段贴地波 | R2–R6、R8 |
| `GroundSeal.kt:45–214`，line、star 及 `Firmament.kt`，window、dial、orbit | 低视角线宽、闭合环、动态刻度、路径书写、玻璃叶片与转轴 | R2、R3、R5、R6 |
| `GroundProfile.kt:18–179`、`Monoliths.kt:38–65,141–212` | 缓存碰撞盒，计算碎石旋转后的底面与安全高度 | R8 |
| `Manifestation.kt`、`SpellTiming.kt`、`Verdict.kt:49–94,136–151`、`Omens.kt:44–54,289–328` | 服务端事件、客户端演出包和多个配方分别启动。迟到、取消和重复播放需要明确边界 | R1、R6、R9 |

**可复现的负载。** 现有本地几何探针在第 96 刻单独测得普通版日蚀 12,156 个顶点（含辉光），像素版在两组地形上分别为 15,548 和 15,840 个顶点，即 3,887 和 3,960 个方片。第 148 刻像素版仍有 5,508 和 5,516 个顶点。数据来自 `build/logs/seraph-client.log` 中的 `ECLIPSE_GEOMETRY`，属于迁移前的量级参考，未测 GPU 帧耗。探针、日志和项目源文件均无需随 PD 发布。

### 2.3 可复用的现有 PD 能力

对照 PD 仓库 `v1.0.37-ALPHA`。表中 Core 指 `shared/core/src/main/kotlin/work/nekow/particledrawing/api/`，Neo 指 `platforms/neoforge-common/src/main/kotlin/work/nekow/particledrawing/api/`。

| 现有入口 | 建议复用 | 仍需补足的行为 |
|---|---|---|
| Neo `ParticleSources.kt`、`ParticleBatch.kt` | 配方、批量控制、变量、替换和冲量 | 本地瞬时点无服务端句柄，不要求逐点加入持久模拟。避免通过 trackAll 每帧下发 |
| Core `ParticleMeshSampler.kt`、`ParticleRecipe.kt` | 三角形快照、按面积取样、法线、UV、面编号与边界字段 | 投影空间最近深度，以及能跨形变保留的绑定。重新按面积分配点数会改变面归属 |
| Core `CurveSampling.kt`、`ParticleTrailGeometry.kt` | 既有自适应采样策略、截面、扭转与长度限制 | 支持作者直接给出本帧完整路径，独立于历史拖尾 |
| Neo `Animation.kt`、`ClientEffects.kt`、`EffectCallbacks.kt` | 播放、变量、锚点、暂停、变速和定位 | 几何、配方、一次性事件按同一播放实例取样 |
| Core `ParticleVisual.kt`、`ParticleSceneMaterial.kt` | 发光、贴图、深度淡出、色散、折射和 emission | 让动态面片和瞬时点共用材质语义，明确深度写入和提交顺序 |
| Neo `ParticleBudget.kt`、`ClientAnimations.kt` | 维度与命名空间隔离、运行状态查询 | 给即时点、候选网格、顶点、临时内存单独记账，避免绕开上限 |

还有三处容易混淆的入口。Core `ParticleRecipe.kt` 已有 `frameLets/frame`，适合声明式的逐帧表现更新。R1 需要宿主 Kotlin 直接计算任意点和拓扑。Neo `ReadableShapes.ground()` 提供坐标基，R8 需要查询真实碰撞形状。Neo `ParticleSources.startInstanced` 与 `burstGpu` 仍按现有适用范围使用，后者有固定锚点、有限寿命和弹道约束，详见 PD `doc/command-v2-design.md` 的执行模式章节。R1 不要求把 Kotlin 回调编译到 GPU。

## 3. P0 接口草案与可移植样例

以下所有 `kotlin` 代码块按出现顺序拼接为一个源文件。仅使用已发布的 PD `Vec3`、`ParticleSceneMaterial` 和 Kotlin 标准库作为依赖。接口由 PD 实现，样例通过参数接收实现。为便于评审，省略包名、加载器注册、Java 重载和具体缓冲区代码。

### R1 · 帧和场景的最小接口

```kotlin
import kotlin.math.*
import work.nekow.particledrawing.math.Vec3
import work.nekow.particledrawing.api.ParticleSceneMaterial

data class Cue(val name: String, val tick: Int)
data class Clip(
    val effect: String, val instance: String, val origin: Vec3,
    val seed: Long, val durationTicks: Int, val startGameTick: Long,
    val cues: List<Cue> = emptyList()
)
interface Playback {
    val active: Boolean
    fun stop()
}
interface LocalScenes {
    fun play(clip: Clip, draw: (Frame) -> Unit): Playback
}
interface Frame {
    val age: Double
    val seed: Long
    val cameraWorld: Vec3
    fun local(translation: Vec3, yaw: Double = 0.0, pitch: Double = 0.0,
              scale: Vec3 = Vec3(1.0, 1.0, 1.0), draw: Frame.() -> Unit)
    fun layer(id: String, style: Style, draw: Canvas.() -> Unit)
}

fun dust(f: Frame) {
    f.layer("dust", Style()) {
        repeat(5_000) { i ->
            val u = (i * 0.61803399 + f.age * 0.017) % 1.0
            val a = i * 2.399963 + f.age * 0.006
            val r = 13.0 + 4.0 * u
            point(r * cos(a), 12.6 + r * sin(a), 0.2,
                  0.19 * sin(PI * u), 0xffffcd74.toInt())
        }
    }
}
```

**帧契约**

- 客户端主线程在已绑定世界的场景管理器上启动。实例键由世界会话、效果资源名和施法实例 ID 组成。同键重复启动返回已有实例，不重置时间。相同效果的不同施法可并存。
- 基础时间采用游戏刻。正常播放时 `age = 当前游戏刻 − startGameTick + partialTick`，活动区间为 `[0, durationTicks)`。未来起点等待，过期起点不补播。首期允许调用方以收包时刻启动，精确跨端对时见 R6。
- 每次视图提取只读当前帧，不能依赖回调次数推进模拟。同一游戏刻可能需要零次或多次绘制，包括截屏、额外视图和暂停。副作用由独立逻辑时钟处理。
- 原点和相机使用世界坐标双精度。几何输入均为当前局部坐标，位置按父变换乘 `T · Ry · Rx · S`，旋转用弧度，最后统一减相机位置再转浮点。点直径、线宽、采样间距以格为单位，默认按世界尺寸解释，非均匀缩放只改变中心路径或表面。
- 提取阶段快照相机和姿态，后续上传只读自有缓冲。Frame、Canvas 和临时写入器不得跨帧持有。回调异常丢弃该次未完成提交，恢复变换栈，错误可定位到实例和图层，其他实例继续。
- stop 幂等。切维度、离开世界、播放到期时释放实例、临时缓冲引用和监听。资源重载使旧管线句柄失效，下一帧重新解析或报告降级。无客户端的专用服务器加载公共类型时不解析客户端渲染类。

### R2、R3、R7 · 共用一份几何描述

```kotlin
enum class GridPlane { VIEW, LOCAL_XZ }
enum class Pass { OPAQUE, ALPHA, ADDITIVE }
data class Grid(
    val pitch: Double, val diameterRatio: Double,
    val plane: GridPlane = GridPlane.VIEW,
    val jitterCells: Double = 0.0, val keepThinLines: Boolean = true
)
data class Style(
    val grid: Grid? = null, val pass: Pass = Pass.OPAQUE,
    val depthWrite: Boolean = pass == Pass.OPAQUE,
    val fullBright: Boolean = true, val doubleSided: Boolean = true,
    val material: ParticleSceneMaterial = ParticleSceneMaterial.NONE
)
interface Canvas {
    fun point(x: Double, y: Double, z: Double, diameter: Double, argb: Int)
    fun triangle(a: Vec3, b: Vec3, c: Vec3, ca: Int, cb: Int, cc: Int)
    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3,
             ca: Int, cb: Int = ca, cc: Int = ca, cd: Int = ca) {
        triangle(a, b, c, ca, cb, cc)
        triangle(a, c, d, ca, cc, cd)
    }
    fun line(a: Vec3, b: Vec3, width: Double, start: Int,
             endWidth: Double = width, end: Int = start)
    fun surface(uSteps: Int, vSteps: Int, at: (Double, Double) -> Vec3,
                color: (Double, Double) -> Int)
}
```

- 每个 layer 绑定一种样式。无网格时直接提交面片和线，指定网格时对同层几何统一取样。`point` 始终直接提交屏幕朝向的方片，跳过网格去重，仍服从场景深度测试和预算。允许同一层混绘。
- 颜色为非预乘 32 位 ARGB，逐顶点插值。四边形按 AC 对角线拆分。零面积三角形不产生 NaN，允许四边形的两个相邻顶点重合形成扇面。线宽是全宽，默认相机朝向，视线与切线平行时提供稳定的备用法向。
- `surface` 在闭区间 [0,1]² 上生成规则参数网格，参数表示分段数。端点一致、邻格共享采样结果。建议提供复用写入器作为高性能重载。基础线、面和点优先于球、圆环、尖刺等便捷构造器。
- 实现可将 `Style` 等静态配置提前编译或缓存。示例为便于阅读直接构造。高频点入口需要支持按原始数值写入，避免为每个点建立 Vec3、闭包、长期 ParticleHandle 或网络对象。

### 接入样例 · 在两种法杖之间复用同一份日蚀几何

该夹具只保留暗面、亮边、日冕外侧的衰减光和第一击裂线。原作中的月影横移、九道日珥和两侧光流可作为第二轮接入内容。调用者传入目标世界坐标、水平朝向、地形抬升量，以及本次施法唯一的实例 ID。分别用不同实例 ID 和两种 pixel 值运行。

```kotlin
val beats = listOf(Cue("cut", 106), Cue("fold", 124), Cue("close", 148))
private const val TAU = 2.0 * PI
private fun smooth(x: Double): Double {
    val u = x.coerceIn(0.0, 1.0)
    return u * u * (3.0 - 2.0 * u)
}
fun show(scenes: LocalScenes, id: String, origin: Vec3, forward: Vec3,
         rise: Double, start: Long, pixel: Boolean): Playback {
    val clip = Clip("axiombreaker:eclipse", id, origin, 921L, 192, start, beats)
    val shadow = Style(grid = if (pixel) Grid(0.50, 1.16) else null)
    val rim = Style(grid = if (pixel) Grid(0.50, 0.76, jitterCells = 0.04) else null)
    val glow = Style(pass = Pass.ADDITIVE, depthWrite = false)
    return scenes.play(clip) { f ->
        if (f.age < 34.0 || f.age >= 148.0) return@play
        f.local(Vec3.ZERO, yaw = atan2(forward.x, forward.z)) {
            local(Vec3(0.0, 50.0 + 1.7 * rise, 46.0), pitch = -0.37) {
                val hub = Vec3(0.0, 12.6, 0.0)
                val lid = 1.0 - smooth((age - 141.0) / 7.0)
                val white = 0xfffffdeb.toInt()
                val gold = 0xffffbd57.toInt()
                val night = 0xff030313.toInt()
                fun p(k: Int, r: Double): Vec3 {
                    val a = TAU * (k % 160) / 160.0
                    val h = sin(a)
                    return hub.add(r * cos(a), r * h * lid * (lid + (1 - lid) * abs(h)), 0.0)
                }
                layer("shadow", shadow) {
                    repeat(160) { i ->
                        triangle(hub, p(i, 12.7), p(i + 1, 12.7), night, night, night)
                    }
                }
                layer("rim", rim) {
                    repeat(160) { i ->
                        quad(p(i, 12.7), p(i + 1, 12.7), p(i + 1, 13.3), p(i, 13.3),
                             white, white, gold, gold)
                    }
                    val cut = smooth((age - 101.0) / 5.0) * (1 - smooth((age - 107.0) / 5.0))
                    if (cut > 0.0) {
                        val d = Vec3(cos(0.29), sin(0.29), 0.0).scale(18.0 * cut)
                        val mid = hub.add(0.0, 0.0, -0.29)
                        line(mid.subtract(d), mid.add(d), 0.23 * cut, white, 0.13 * cut, gold)
                    }
                }
                if (pixel) dust(this) else layer("corona", glow) {
                    repeat(160) { i ->
                        fun behind(k: Int, r: Double) = p(k, r).add(0.0, 0.0, 0.1)
                        quad(behind(i, 12.0), behind(i + 1, 12.0),
                             behind(i + 1, 19.0), behind(i, 19.0),
                             0x99ff8736.toInt(), 0x99ff8736.toInt(), 0x00ff8736, 0x00ff8736)
                    }
                }
            }
        }
    }
}
```

### R3 · 几何体如何变成离散方粒

**视角投影算法。** 以当前图层的变换后原点为网格中心。用相机指向中心的方向作为深度轴，构建正交横纵轴。投影到以格为单位的平面，横纵坐标除以 pitch，深度保持世界单位。遍历三角形覆盖的格点，以重心权重插值颜色、位置和深度。每个格点保留最靠近相机的一份样本，按真实深度重建位置，最后以相机朝向绘制小方片。网格随图层定位，采样间距不随窗口分辨率改变。

| 原项目分层 | pitch（格） | 基准和例外 |
|---|---:|---|
| 天空星盘 SKY | 0.72 | 视角网格，保留细线 |
| 日蚀 ECLIPSE | 0.50 | 暗面直径约为间距的 1.14–1.18 倍，亮边约 0.7–0.85 倍，光尘直接提交 |
| 空间断层 IRIS | 0.245 | 视角网格配合独立粒流，局部纵向缩放 0.67 |
| 浮石和地面结构 STONE | 0.185 | 法阵笔画单独沿长度每约 0.33 格取点，避免低视角消失 |
| 冲击波 WAVE | 0.205 | 固定地面 XZ 网格，重叠点取较高表面，真实三维坐标参与遮挡 |

**必须明确的细节**

1. 同一图层内去重。不同图层不得串用同一个最近深度结果。跨图层遮挡交给场景深度。共面候选用确定性次序打破平局，例如固定的图元索引。
2. 细长三角形和宽度小于 pitch 的线允许按最长边或中轴补点。曲线接缝采用半开区间，避免两段端点重复增亮。相机与中心重合或正上方俯视时用确定性备用基底。
3. 直径为 `pitch × diameterRatio`。抖动以格点间距为单位，使用实例 seed、图层和格点坐标作为稳定随机源。暂停时不重抽，缩放模型时不把深度误乘 pitch。由作者指定遮光层，避免根据 RGB 猜测遮挡语义。
4. 原项目固定 256×256 缓存仅是参考。超出范围要有诊断，可选择分块或整体增大间距。禁止悄然切掉翼尖。提交结束只清理本帧触及的格点，异常也要清理。
5. 表面均匀采样可复用 `ParticleMeshSampler`。对象空间体素、轮廓边、封闭体积等列为后续候选。若提供体积填充，需先定义非封闭网格的处理。投影格点随视角变化，不能用于持久碎片身份。

### R7 · 基础材质约定

| 模式 | 混合与深度 | 真实用例 |
|---|---|---|
| OPAQUE | 全亮、默认双面，深度测试并写入 | 月影遮住背后的光和流线 |
| ALPHA | 普通透明混合，测试深度，默认不写入，遵循 PD 可用的有序透明路径 | 淡出碎屑、玻璃薄边 |
| ADDITIVE | 源 Alpha 加权叠加，测试深度且不写入 | 日冕和接触点光晕，必须被地形与暗面遮挡 |

优先按不透明、透明、辉光提交。同一视图的混合顺序可预测，后端负责适配反向深度等平台差异。全亮表示不受环境光变暗，泛光、加法混合和动态光源各自独立。像素版应能完全关闭连续辉光。

P2 增加能力查询和材质注册。建议通过资源 ID 选择注册的材质，返回支持的场景采样、折射、色散、泛光、透明排序能力。缺少可选效果时保留基础颜色与遮挡，报告一次降级原因。无法保证硬性遮挡时应明确拒绝该层并让调用方选择备用绘制。材质切换不应改变其他模组、地形或下一帧的渲染状态。

## 4. P1 动画能力

### R4 · 让形变中的表面真正碎裂

现有九片琉璃由参数曲面和直接计算的粒流构成。离开曲面后的轨迹仍由作者写公式，缺少把一部分样本交给自由粒子模拟的统一流程。这里是希望新增的表现能力。

```kotlin
fun interface SurfacePose {
    fun at(tick: Double, u: Double, v: Double): Vec3
}
data class Release(
    val tick: Int, val inherit: Double, val lifetime: Int,
    val impulse: Vec3, val maxCount: Int
)
interface Binding {
    fun detach(eventId: String, rule: Release, pick: (Long, Double, Double) -> Boolean)
}
interface Attachments {
    fun bind(id: String, count: Int, seed: Long, pose: SurfacePose): Binding
}
fun blade(a: Attachments) {
    val leaf = a.bind("leaf-0", 512, 42L) { t, u, v ->
        val angle = 0.043 * (t - 124.0) + (1.0 - u) * 0.92
        val r = 2.78 + 9.69 * u
        Vec3(r * cos(angle), r * sin(angle), (v - 0.5) * 4.58 * sin(PI * u))
    }
    leaf.detach("tip", Release(142, 0.8, 24, Vec3(0.0, 0.06, 0.0), 96)) {
        _, u, _ -> u > 0.82
    }
}
```

- 在场景初始化时绑定一次。参数曲面使用稳定的 (u,v)，任意三角网格使用稳定面 ID 与重心权重。首次采样可按面积加权。相机移动、面片面积变化或渲染帧率变化不应重置身份。优先提供独立绑定表以维持现有 ParticleSeed 的二进制兼容。
- 每个逻辑刻更新已绑定位置。第 t 刻释放时取 `Pworld(t)` 和 `Pworld(t−1)`。初速为 `inherit × (Pworld(t) − Pworld(t−1)) + impulse`，单位格/刻，父级旋转和缩放计入，摄像机运动不计入。缺少历史或发生传送时默认丢弃继承项，允许作者显式覆盖。
- 按样本稳定 ID 选取并截断。仅对成功创建的自由粒子移除原绑定，预算不足时默认让其余样本继续附着。场景实例、绑定 ID、事件 ID 联合去重。成功脱离后不受父级变换影响，走 PD 现有寿命、拖尾、力场和退场逻辑。
- P1 支持固定拓扑。拓扑变化时指明失效面并提供重新绑定或清除策略，避免静默绑定到另一片叶子。后续可扩展按稳定 ID 回收、重聚及受击区域筛选。区分自然退场和强制卸载，前者允许碎片走完寿命，后者立即清理。

### R5 · 路径、飘带和沿边粒流

```kotlin
fun interface Path3 { fun at(u: Double): Vec3 }
interface Paths {
    fun ribbon(path: Path3, maxGap: Double, limit: Int, reveal: Double,
               width: (Double) -> Double, twistRad: (Double) -> Double,
               color: (Double) -> Int)
    fun sample(path: Path3, spacing: Double, limit: Int, closed: Boolean,
               emit: (Double, Vec3) -> Unit)
}
fun drawArc(paths: Paths, canvas: Canvas, age: Double) {
    val arc = Path3 { u ->
        val a = 1.7 * PI * u + 0.02 * age
        Vec3(17.5 * cos(a), 0.32, 17.5 * sin(a))
    }
    paths.ribbon(arc, 0.25, 512, smooth(age / 24.0),
        { u -> 0.38 * sin(PI * u) }, { u -> PI * u }, { 0xffffcd74.toInt() })
    paths.sample(arc, 0.33, 512, false) { u, p ->
        if (u <= smooth(age / 24.0)) canvas.point(p.x, p.y, p.z, 0.18, 0xfffffdeb.toInt())
    }
}
```

路径参数和长度进度分开处理。先建立或更新累计弧长表，reveal、width、twistRad 和 sample 回调接收归一化弧长。折线、三次贝塞尔和参数曲线共用同一接口。静态曲线可缓存，动态曲线按当前姿态重算。路径条带跟随相机或使用平行移动标架，连续过拐点不突然翻面。闭环最后一格不重复首点，重复控制点与零长度段不产生非有限值。实际达到 limit 时回报受限，保留完整路径并减少采样密度。既有拖尾 API 的角度字段为度，适配时转换一次。

### R6 · 跨图层时序

```kotlin
interface Timeline : Playback {
    fun at(cue: String, action: (eventTick: Int) -> Unit)
    fun pause()
    fun resume()
    fun seek(tick: Double)
    fun speed(factor: Double)
}
fun connect(t: Timeline, emit: (String, Int) -> Unit) {
    for (cue in beats) t.at(cue.name) { tick -> emit(cue.name, tick) }
}
```

建议在现有播放句柄之上提供适配器，允许在首次推进前完成注册。样例的 emit 只触发本地视觉事件。实际接入时无需重复启动服务端已播放的配方。

| 行为 | 建议语义 |
|---|---|
| 正常推进 | 逻辑时间从 a 到 b，按时间顺序触发 (a,b] 内标记，首次从 0 启动时含第 0 刻。同刻按声明顺序，绘制函数不发事件 |
| 晚到或 seek | 直接取目标时刻的连续状态，默认不补发历史爆发。回退不重发同一实例已消费的事件。需要重新演示时显式新建实例 |
| 有状态碎片 | 精确 seek 需要快照或有界重演。没有支持时返回明确的能力状态，清除过期自由粒子并按确定性绑定重建，禁止把未来碎片留在过去 |
| 暂停或变速 | 暂停冻结年龄和噪声，仍允许视角更新。仅接受有限正速率。与现有毫秒 API 对接时正常 20 TPS 下 1 刻对应 50 ms，世界停顿时不跟墙钟运行 |
| 多人对时 | 可由已有施法包传实例 ID、种子和可换算的开始刻，明确服务器时钟和本地时钟偏移。当前 Manifestation 只含中心、朝向、rise、pixel，接收时从本地开始，不能假设已经精确同步 |
| 中断 | 按实例停止后不再执行后续回调。几何和由该实例拥有的粒子资源一同释放。外部句柄仅在显式移交所有权后托管 |

原作在第 106 刻沿 0.29 弧度方向切开暗面和目标，第 124 刻九道日珥与九片琉璃共享角度，第 141–148 刻上下亮边闭合，第 148 刻闪光，第 168 刻波前到达 18 格，第 176 刻日蚀余光结束，第 192 刻整场结束。视觉延迟、预算或 seek 永远不能触发服务端玩法回调。

## 5. R8 · 已加载地形快照和贴地绘制

`GroundProfile` 在施法开始时读取以落点为中心的 43×43 列，垂直范围为落点下 32 格至上 24 格，裁到维度高度。只读已加载区块，缓存碰撞盒。服务端据此决定抬升，客户端用本地快照放置饰物。实际物品的波纹不能用单个中心点的地面高度代替整个弧段的足迹。

```kotlin
data class FloorHit(val y: Double, val complete: Boolean, val hasSurface: Boolean = true)
interface Terrain {
    fun snapshot(origin: Vec3, yaw: Double, reach: Int, below: Int, above: Int): Heights
}
interface Heights {
    fun peak(radius: Double): FloorHit
    fun floorAt(local: Vec3, halfWidth: Double, bottom: Double, feather: Double): FloorHit
}
fun waveVertex(h: Heights, elapsed: Double, i: Int): Vec3? {
    val r = 1.5 + 16.5 * (elapsed / 20.0).coerceIn(0.0, 1.0)
    val a = TAU * (i % 128) / 128.0
    val p = Vec3(r * cos(a), 0.0, r * sin(a))
    val hit = h.floorAt(p, 0.93 + 0.41, 0.0, 1.5)
    return if (hit.complete && hit.hasSurface) p.add(0.0, hit.y + 0.13, 0.0) else null
}
```

- 在绑定世界的合法读线程上创建快照。查询阶段只读快照，无区块加载、世界写入或逐帧重新扫描。超出快照、相邻碰撞体缺数据或跨未加载区块时标记 complete=false。调用者可跳过对应弧段，不能用零高连接两侧形成尖刺。
- 返回 y 相对于 origin。peak 查询水平圆盘所交碰撞盒的最高点，最低为 0。floorAt 先将局部 XZ 旋回世界坐标，在半宽 halfWidth 的水平正方形内取碰撞顶，最低为 bottom。外围 feather 格平滑过渡，不能降低足迹内的安全高度。已知空区域返回 complete=true、hasSurface=false，未知区域以 complete=false 为准，所有半径、范围和羽化参数在分配前校验。
- 正确处理上、下半砖，旋转楼梯，多盒形状以及伸出来源方块的碰撞体。原项目额外扫描邻列。快照针对从上方贴地的表现，洞穴内寻找脚下最近可站面可作为独立查询模式。后续可增加法线、表面颜色和按区块失效缓存。
- 当前玩法选取 `max(peak(17.35), peak(19.8) − 6)` 作为 rise，属于调用方策略。波纹半宽保守取 0.41，128 段外圈最长弦约 0.9 格，因此示例为弦长额外留了 0.93 格。碎石旋转时还要考虑半高和至少 0.06 格净空。

## 6. R9 · 资源上限、性能与可观测性

**P0 的最低要求。** 现有粒子和发射器预算继续生效。新增即时数据单独计费，按世界、命名空间、实例和视图汇总。持久粒子在逻辑刻计数，瞬时提交按渲染帧计数。裁剪、取消、异常后归还资源。不要用「活跃粒子数为零」说明一场即时几何没有成本。

| 预算项 | 在哪里限制 | 超限建议 |
|---|---|---|
| 场景实例数、层数 | 播放和层登记前 | 返回拒绝原因，不留下半注册状态 |
| 候选三角形、网格格点、路径细分 | 展开图元和申请缓存之前 | 检查乘法溢出与极小 pitch，先估算包围范围，必要时统一降采样 |
| 直接点、投影点、最终顶点及上传字节 | 汇入顶点缓冲前 | 优先保留遮光轮廓、焦点和关键笔画，按稳定 ID 抽稀装饰，整图元提交 |
| 持久绑定、释放速率和活动碎片 | R4 绑定或脱离前 | 预留容量，拒绝的碎片继续附着，释放的碎片转入正常生命周期记账 |
| 地形列数、碰撞盒数、临时内存 | 创建快照或扩大缓存之前 | 返回受限或不完整状态，禁止强制加载区块 |

建议提供 `stats(instanceId, layerId)`，至少能读取原始图元、候选格、有效格、直接点、丢弃原因、最终顶点、批次数、CPU 采样时间、上传字节和缓存高水位。提供能力查询和限频日志。批处理应按照兼容材质、渲染阶段和视图合并，保留透明顺序与层间深度语义。

**P2 自动 LOD。** 支持基于投影尺寸和距离调整 pitch、路径细分及装饰比例。使用滞回避免在距离临界点反复跳变。变更间距时保持暗面直径比例，保留首尾点和小尺寸轮廓。LOD 不能改变轨迹时钟、事件时刻或稳定样本身份。建议允许固定质量以录制可比的性能数据。

**基准方案。** 同一客户端、JVM 参数、视距、分辨率、光影和地形下比较旧实现、PD 新实现和关掉演出的对照。建议 1280×800、FOV 70、相距 30 格，分别测单实例和四实例，直接点 5k / 20k / 50k，另测日蚀与完整场景。预热 3 次后采集至少 10 次，报告中位数与 P95 帧耗、CPU 提取、可取得的 GPU 时间、分配量、GC、上传量及降级次数。GPU 计时缺失须注明。首轮先建立对照，不承诺未经测量的 FPS。硬性检查包括无逐帧网络同步、无每点长期句柄、缓存预热后同负载不持续增长、取消后实例计数回到基线。

### 建议的扩展入口

下列签名以表格说明可选的注册和观测能力，避免将策略写死在每一次点提交中。实现时可按现有 PD 命名调整。资源名沿用命名空间形式。全局限制始终有效，调用方只能收紧自己的上限。

| 入口草案 | 返回值和调用规则 |
|---|---|
| `renderer.capabilities(): Capabilities` | 返回后端支持的 pass、场景材质字段、深度策略、单批顶点上限，以及是否支持有序透明。资源重载后重新查询 |
| `renderer.registerMaterial(id, spec, fallback): MaterialKey` | 在注册阶段绑定只读材质描述。重复 ID 且配置不同应拒绝，fallback 不能成环。帧内以材质键选择样式，避免暴露平台的可变管线对象 |
| `scenes.play(clip, limits, quality, draw): Playback` | 在 R1 入口外增加可选重载。limits 至少包含帧点数、顶点数、网格候选数和临时字节。quality 可固定或设为按屏幕投影直径分档，包含切换滞回 |
| `frame.layer(id, style, priority, draw)` | 建议分主体、轮廓、装饰三个优先级。关键层预留预算，装饰层先降级。优先级只参与预算，不改变深度顺序 |
| `playback.stats(layerId): FrameStats` | 返回最近完成帧的只读统计，含实例 ID、视图、帧号、预算命中项和实际选择的 LOD。默认关闭高成本计时 |
| `playback.onLimited(listener): Subscription` | 由主线程按原因合并通知，避免逐点回调。可主动取消订阅，场景结束自动解绑 |

## 7. 验收清单

**本提案的自检范围。** 7 段 Kotlin 已按顺序拼接，用 Kotlin 2.4.10、JDK 25、PD 1.0.37-ALPHA 对照编译。计数用的测试替身在 0、33.75、96.25、106、124、147.5、148、176 刻分别调用两种风格。活动区间内，示例的普通版提交 800 个三角形，像素版提交 480 个待采样三角形和 5,000 个独立点，106 刻另各提交一条线。平地波前第 20 刻的首尾点均为 (18, 0.13, 0)。这些结果仅验证示例的类型和提交逻辑，不包含光栅化、实际粒子模拟或性能结论。

建议将数学与采样测试放在平台无关模块，遮挡、着色和生命周期用真实客户端验证。以下是新 API 的待验收项。现有模组通过的测试只能作为参照。

| 用例 | 操作和输入 | 可判定结果 |
|---|---|---|
| T01 · R1 | 运行 dust，冻结在 96.25 刻，原视图重复提取两次 | 每次提交 5,000 点，坐标和颜色一致，逻辑存活数不翻倍，网络不新增坐标包 |
| T02 · R1/R6 | 同时播放两个实例，重复播放同键，停止其中一个两次，再切世界 | 同键不叠加，另一实例正常，切世界后无残留、无跨世界回调 |
| T03 · R2 | 绘制带四色顶点的四边形、退化扇面、变宽线和 4×3 参数面，父级旋转并缩放 | AC 共享边无裂缝，参数面 12 个单元、24 个三角形，零面积不崩溃，后续层的姿态不被污染 |
| T04 · R3 | 两张不同深度的重叠面同层提交，再倒序提交，增加一个独立点 | 每格只有近面，倒序结果一致，独立点单独计费。不同层允许同格，依赖真实深度遮挡 |
| T05 · R3 | 0.50 间距、1.16 倍直径画暗面，0.76 倍画亮边。正视、斜视、俯视并改变窗口大小 | 正视中央没有规律性天空漏光，亮边可辨方粒。超大投影不静默裁切，竖直视角无 NaN |
| T06 · R7 | 日冕从暗面背后伸出，前方放墙，再在辉光后绘制可见测试物 | 墙能遮挡，暗面不透光，外缘有衰减，辉光不挡随后应可见的物体。像素版无连续泛光 |
| T07 · R4 | 绑定平面匀速每刻向 X 移动 0.5 格，继承 0.8，加 Y 冲量 0.06。在 30 和 120 FPS 各释放一次 | 首速度均为 (0.4,0.06,0) 格/刻，脱离当刻不跳位，重复事件不增殖。释放后改变父变换无影响 |
| T08 · R5 | 10 格直线路径，显现 50%，采样间隔 0.25。追加相同控制点，再测闭环和极低上限 | 可见终点为第 5 格，重复点不翻面，闭环不重复首点，低上限报告受限 |
| T09 · R6 | 从 105.5 推进到 124.5，暂停，定位到 100，再推进至 149 | 首次按顺序各触发 cut、fold 一次。暂停和回退不重复，close 仅一次。零游戏伤害回调 |
| T10 · R8 | 平地、半砖、楼梯、5 格斜坡，偏航 0、0.4537、2.11 弧度。再测试未加载邻区块 | 已知区域内碎石最低点净空至少 0.06 格，波纹可见几何净空大于 0.05 格。未知区域明确返回不完整，加载区块数不增加 |
| T11 · R9 | 四实例叠加，超低预算、非法间距、NaN、极大细分值、故意抛异常，再正常播放 | 可定位失败层，预算不溢出，缓存不串色，下一场正常。无静默无限分配 |
| T12 · 集成 | 普通和像素各施法一次，五个实体，途中换手，检查 96、106、124、141、148、168、192 刻 | 风格不随换手改变，三击与原时序一致，原配方仍只触发一次对应事件，镜头及 FOV 不被改动，结束后清理 |
| T13 · 兼容 | 专用服务器启动、客户端资源重载、可选着色器关闭或不可用、旧版配方回归 | 服务端无客户端类加载错误，旧入口仍可用，可选能力缺失有可诊断回退 |

## 8. 分批交付与接入顺序

1. **先交付 R1、R2、R3、R7 基础和 R9 保护。** 附一个独立的日蚀夹具和 T01–T06、T11、T13 的结果。AxiomBreaker 可先写 `SpellMesh → Canvas` 适配器，仅替换天空层。按风格保留旧实现作为对照开关，同一层一次只走一个后端。
2. **再交付 R4、R5、R6。** 用一片翻卷琉璃验证稳定身份，再扩展至九片。接入法阵和光流，复用原有时序、粒子配方与音效。跑 T07–T09、T12，比较 30 与 120 FPS 下的释放数量和速度。
3. **最后交付 R8、R7 扩展和 R9 自动 LOD。** 用地形夹具跑 T10，提交四实例基准和兼容矩阵。地形模块可独立并行开发。客户端快照只用于视觉，服务器按照自己的权威数据处理实体。
4. **交接材料。** 建议每批附公开签名、Kotlin 调用样例、Java 可用入口、线程与生命周期说明、预算及回退说明、测试命令和实际未覆盖的平台。若需要改网络协议，单列版本、能力协商和旧端行为。基础阶段维持现有配方、命令和存档兼容。

**AxiomBreaker 侧回归入口。** 使用 JDK 25，在项目根目录执行 `./gradlew.bat -I gradle/verifySpell.gradle runGameTestServer` 和 `./gradlew.bat build`。可附加 `-PpdJar=本地测试包路径`。前者覆盖玩法与时序，客户端绘制仍需通过 `./gradlew.bat runClient` 验证。两把物品为 `axiombreaker:hoarfrost` 和 `axiombreaker:hoarfrost_pixel`，在开阔地距目标约 30 格测试。无需导入旧工程的临时探针即可按上表复现。
