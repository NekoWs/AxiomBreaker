# Axiom Breaker

Minecraft Java 版的单人法术模组。用九把法杖拔起山体、劈开大地，或召下天印。

## 安装

在 Minecraft 26.3 上安装 NeoForge 26.3.0.101 或更高版本，将 Axiom Breaker 和 [ParticleDrawing 1.0.41-BETA（NeoForge 26.3）](https://github.com/NekoWs/ParticleDrawing/releases/download/v1.0.41-BETA/particledrawing-26.3-neoforge-1.0.41-BETA.jar) 放入 `mods` 文件夹。

## 物品获取

在创造模式的「战斗」标签页中找到全部法杖，或使用下列命令。

| 法杖 | 获取命令 |
| --- | --- |
| 天律 · 掌界 | `/give @s axiombreaker:grasp` |
| 天律 · 错界 | `/give @s axiombreaker:rift` |
| 天律 · 镇界 | `/give @s axiombreaker:seal` |
| 天灾 · 焚星逆卷 | `/give @s axiombreaker:starfire_maelstrom` |
| 深渊凝视 · 不可名状之瞳 | `/give @s axiombreaker:abyssal_gaze` |
| 天律 · 归于无名 | `/give @s axiombreaker:hoarfrost` |
| 天律 · 归于无名（像素版） | `/give @s axiombreaker:hoarfrost_pixel` |
| 天律 · 九重琉璃 | `/give @s axiombreaker:ninefold_glass` |
| 天律 · 九重琉璃（像素版） | `/give @s axiombreaker:ninefold_glass_pixel` |

## 施法

- **掌界**　开启下方的掌界规则后，按住右键抬高准心，松手安放浮岛。再次按住，等星核闪光后松手投掷。
- **错界**　按住右键划出斩线，松手斩击。
- **镇界**　瞄准地面或水面，按住右键蓄力，松手落印。
- **其他法杖**　瞄准生物或地面，右键施法。

## 地形破坏

三项规则独立生效，默认关闭。**地形改动会永久保存，建议先备份存档。**

| 法杖 | 开启命令 |
| --- | --- |
| 掌界 | `/gamerule axiombreaker:grasp_break_blocks true` |
| 错界 | `/gamerule axiombreaker:rift_break_blocks true` |
| 镇界 | `/gamerule axiombreaker:seal_break_blocks true` |

将 `true` 改为 `false` 可关闭对应规则，已改变的地形不会恢复。
