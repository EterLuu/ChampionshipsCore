# Bingo 任务图像来源与图集说明

本目录的图标资源由 ChampionshipsCore 和 World Worker 打包共用：所有物品与方块图标统一打包在 `items.png` 中，映射索引记录在 `item_atlas.json` 中，物品与生物索引及对应图像均按命名空间 ID 字母序排列。

## 图像处理规格

- **事件徽标（`stat_event.png`）**：绿色对勾徽标改编自 Kenney **Game Icons** 图包中的对勾轮廓，采用 Creative Commons CC0 许可（许可本身不要求署名，本文件保留来源记录）。打包图像已按 Minecraft 地图调色板缩减像素、重新着色并添加描边与阴影。
- **常规方块与物品图标**：保留原图像素风格和透明通道，使用最近邻算法缩放至 22×22；原木、去皮原木和木板原图为不透明平面纹理。
- **栅栏、栅栏门与置物架**：保持原始 16×16 像素不缩放，居中放置在 22×22 图格的 `(3, 3)` 偏移处，与图集中原有栅栏、栅栏门和置物架的透明轮廓逐像素一致。
- **杨木变体（`minecraft:poplar_wood`、`minecraft:stripped_poplar_wood`）**：沿用图集中其余 18 组原木与木头的存储约定，各自占用独立槽位并复用对应原木图标像素。

## 图像来源清单

### 杨木与菇类方块

| 物品 ID | 原始图像 |
| --- | --- |
| `minecraft:red_poplar_leaves` | [红色杨树树叶](https://zh.minecraft.wiki/images/BlockSprite_red-poplar-leaves.png?1fcae) |
| `minecraft:orange_poplar_leaves` | [橙色杨树树叶](https://zh.minecraft.wiki/images/BlockSprite_orange-poplar-leaves.png?5ebe6) |
| `minecraft:yellow_poplar_leaves` | [黄色杨树树叶](https://zh.minecraft.wiki/images/BlockSprite_yellow-poplar-leaves.png?38a7e) |
| `minecraft:poplar_sapling` | [杨树树苗](https://zh.minecraft.wiki/images/Invicon_Poplar_Sapling.png?15e52) |
| `minecraft:poplar_log` | [杨木原木](https://zh.minecraft.wiki/images/BlockSprite_poplar-log.png?91c26) |
| `minecraft:stripped_poplar_log` | [去皮杨木原木](https://zh.minecraft.wiki/images/BlockSprite_stripped-poplar-log.png?4a8fd) |
| `minecraft:poplar_planks` | [杨木木板](https://zh.minecraft.wiki/images/BlockSprite_poplar-planks.png?e83bc) |
| `minecraft:poplar_button` | [杨木按钮](https://zh.minecraft.wiki/images/BlockSprite_poplar-button.png?cf1e4) |
| `minecraft:poplar_door` | [杨木门](https://zh.minecraft.wiki/images/BlockSprite_poplar-door.png?7d12c) |
| `minecraft:poplar_trapdoor` | [杨木活板门](https://zh.minecraft.wiki/images/BlockSprite_poplar-trapdoor.png?3310e) |
| `minecraft:poplar_stairs` | [杨木楼梯](https://zh.minecraft.wiki/images/BlockSprite_poplar-stairs.png?01fe8) |
| `minecraft:poplar_slab` | [杨木台阶](https://zh.minecraft.wiki/images/BlockSprite_poplar-slab.png?67711) |
| `minecraft:poplar_sign` | [杨木告示牌](https://zh.minecraft.wiki/images/BlockSprite_poplar-sign.png?8c7ae) |
| `minecraft:poplar_hanging_sign` | [悬挂式杨木告示牌](https://zh.minecraft.wiki/images/BlockSprite_poplar-hanging-sign.png?881f8) |
| `minecraft:poplar_pressure_plate` | [杨木压力板](https://zh.minecraft.wiki/images/BlockSprite_poplar-pressure-plate.png?b2467) |
| `minecraft:poplar_fence` | [杨木栅栏](https://zh.minecraft.wiki/images/BlockSprite_poplar-fence.png?be8b7) |
| `minecraft:poplar_fence_gate` | [杨木栅栏门](https://zh.minecraft.wiki/images/BlockSprite_poplar-fence-gate.png?f1e09) |
| `minecraft:poplar_shelf` | [杨木置物架](https://zh.minecraft.wiki/images/BlockSprite_poplar-shelf.png?2acf4) |
| `minecraft:shelf_mushroom` | [层架蘑菇](https://zh.minecraft.wiki/images/BlockSprite_shelf-mushroom.png?550b4) |

### 草铺、灌木、船与探险地图

| 物品 ID | 原始图像 |
| --- | --- |
| `minecraft:straw_bed` | [草铺](https://zh.minecraft.wiki/images/BlockSprite_straw-bed.png?eba33) |
| `minecraft:red_shrub` | [红色灌木](https://zh.minecraft.wiki/images/BlockSprite_red-shrub.png?0485a) |
| `minecraft:poplar_boat` | [杨木船](https://zh.minecraft.wiki/images/ItemSprite_poplar-boat.png?1b4a1) |
| `minecraft:poplar_chest_boat` | [杨木运输船](https://zh.minecraft.wiki/images/ItemSprite_poplar-boat-with-chest.png?1b4a1) |
| `minecraft:abandoned_camp_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_abandoned-camp-map.png?a4067) |
| `minecraft:buried_ancient_city_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_buried-ancient-city-map.png?6757f) |
| `minecraft:buried_mineshaft_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_buried-mineshaft-map.png?987a4) |
| `minecraft:buried_treasure_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_buried-treasure-map.png?de81e) |
| `minecraft:buried_trial_chambers_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_buried-trial-chambers-map.png?128c7) |
| `minecraft:desert_pyramid_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_desert-pyramid-map.png?987a4) |
| `minecraft:desert_village_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_desert-village-map.png?4cb5b) |
| `minecraft:jungle_pyramid_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_jungle-pyramid-map.png?128c7) |
| `minecraft:ocean_monument_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_ocean-monument-map.png?7e86b) |
| `minecraft:plains_village_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_plains-village-map.png?3b8a9) |
| `minecraft:savanna_village_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_savanna-village-map.png?021d7) |
| `minecraft:snowy_village_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_snowy-village-map.png?86317) |
| `minecraft:taiga_village_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_taiga-village-map.png?d3e9b) |
| `minecraft:swamp_hut_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_swamp-hut-map.png?7e86b) |
| `minecraft:warm_ocean_ruins_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_warm-ocean-ruins-map.png?6757f) |
| `minecraft:woodland_mansion_map` | [原图](https://zh.minecraft.wiki/images/ItemSprite_woodland-mansion-map.png?7e86b) |

### 16 色羊毛与混凝土楼梯、台阶

来自中文 Minecraft Wiki 的 [羊毛楼梯](https://zh.minecraft.wiki/w/%E7%BE%8A%E6%AF%9B%E6%A5%BC%E6%A2%AF#%E7%A0%B4%E5%9D%8F)、[羊毛台阶](https://zh.minecraft.wiki/w/%E7%BE%8A%E6%AF%9B%E5%8F%B0%E9%98%B6#%E7%A0%B4%E5%9D%8F)、[混凝土楼梯](https://zh.minecraft.wiki/w/%E6%B7%B7%E5%87%9D%E5%9C%9F%E6%A5%BC%E6%A2%AF#%E7%A0%B4%E5%9D%8F) 与 [混凝土半砖](https://zh.minecraft.wiki/w/%E6%B7%B7%E5%87%9D%E5%9C%9F%E5%8D%8A%E7%A0%96#%E7%A0%B4%E5%9D%8F) 页面，共 64 张 BlockSprite 图像：

| 物品 ID | 原始图像 |
| --- | --- |
| `minecraft:white_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_white-wool-stairs.png?e844e) |
| `minecraft:light_gray_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-gray-wool-stairs.png?6a204) |
| `minecraft:gray_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_gray-wool-stairs.png?75d36) |
| `minecraft:black_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_black-wool-stairs.png?36648) |
| `minecraft:brown_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_brown-wool-stairs.png?36648) |
| `minecraft:red_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_red-wool-stairs.png?e844e) |
| `minecraft:orange_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_orange-wool-stairs.png?80957) |
| `minecraft:yellow_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_yellow-wool-stairs.png?4af10) |
| `minecraft:lime_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_lime-wool-stairs.png?6a204) |
| `minecraft:green_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_green-wool-stairs.png?75d36) |
| `minecraft:cyan_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_cyan-wool-stairs.png?36648) |
| `minecraft:light_blue_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-blue-wool-stairs.png?6a204) |
| `minecraft:blue_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_blue-wool-stairs.png?36648) |
| `minecraft:purple_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_purple-wool-stairs.png?e844e) |
| `minecraft:magenta_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_magenta-wool-stairs.png?80957) |
| `minecraft:pink_wool_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_pink-wool-stairs.png?80957) |
| `minecraft:white_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_white-wool-slab.png?5c52a) |
| `minecraft:light_gray_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-gray-wool-slab.png?c86d8) |
| `minecraft:gray_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_gray-wool-slab.png?20f03) |
| `minecraft:black_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_black-wool-slab.png?7c1a7) |
| `minecraft:brown_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_brown-wool-slab.png?4a2d7) |
| `minecraft:red_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_red-wool-slab.png?b7079) |
| `minecraft:orange_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_orange-wool-slab.png?2411c) |
| `minecraft:yellow_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_yellow-wool-slab.png?5c52a) |
| `minecraft:lime_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_lime-wool-slab.png?e0f36) |
| `minecraft:green_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_green-wool-slab.png?20f03) |
| `minecraft:cyan_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_cyan-wool-slab.png?20f03) |
| `minecraft:light_blue_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-blue-wool-slab.png?3df78) |
| `minecraft:blue_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_blue-wool-slab.png?e5210) |
| `minecraft:purple_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_purple-wool-slab.png?b7079) |
| `minecraft:magenta_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_magenta-wool-slab.png?e0f36) |
| `minecraft:pink_wool_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_pink-wool-slab.png?2411c) |
| `minecraft:white_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_white-concrete-stairs.png?18ec8) |
| `minecraft:light_gray_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-gray-concrete-stairs.png?7619f) |
| `minecraft:gray_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_gray-concrete-stairs.png?af5d3) |
| `minecraft:black_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_black-concrete-stairs.png?680ab) |
| `minecraft:brown_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_brown-concrete-stairs.png?b5369) |
| `minecraft:red_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_red-concrete-stairs.png?18ec8) |
| `minecraft:orange_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_orange-concrete-stairs.png?72365) |
| `minecraft:yellow_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_yellow-concrete-stairs.png?680ab) |
| `minecraft:lime_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_lime-concrete-stairs.png?7619f) |
| `minecraft:green_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_green-concrete-stairs.png?e5585) |
| `minecraft:cyan_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_cyan-concrete-stairs.png?b5369) |
| `minecraft:light_blue_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-blue-concrete-stairs.png?e5585) |
| `minecraft:blue_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_blue-concrete-stairs.png?b5369) |
| `minecraft:purple_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_purple-concrete-stairs.png?72365) |
| `minecraft:magenta_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_magenta-concrete-stairs.png?7619f) |
| `minecraft:pink_concrete_stairs` | [原图](https://zh.minecraft.wiki/images/BlockSprite_pink-concrete-stairs.png?72365) |
| `minecraft:white_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_white-concrete-slab.png?e10a1) |
| `minecraft:light_gray_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-gray-concrete-slab.png?d4a0a) |
| `minecraft:gray_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_gray-concrete-slab.png?20d10) |
| `minecraft:black_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_black-concrete-slab.png?02be9) |
| `minecraft:brown_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_brown-concrete-slab.png?b7857) |
| `minecraft:red_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_red-concrete-slab.png?e10a1) |
| `minecraft:orange_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_orange-concrete-slab.png?67a29) |
| `minecraft:yellow_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_yellow-concrete-slab.png?02be9) |
| `minecraft:lime_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_lime-concrete-slab.png?d4a0a) |
| `minecraft:green_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_green-concrete-slab.png?20d10) |
| `minecraft:cyan_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_cyan-concrete-slab.png?b7857) |
| `minecraft:light_blue_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_light-blue-concrete-slab.png?20d10) |
| `minecraft:blue_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_blue-concrete-slab.png?d8ed4) |
| `minecraft:purple_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_purple-concrete-slab.png?e10a1) |
| `minecraft:magenta_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_magenta-concrete-slab.png?d4a0a) |
| `minecraft:pink_concrete_slab` | [原图](https://zh.minecraft.wiki/images/BlockSprite_pink-concrete-slab.png?67a29) |

### 16 色坐垫

来自中文 Minecraft Wiki [坐垫页面](https://zh.minecraft.wiki/w/%E5%9D%90%E5%9E%AB#ID)，共 16 张 ItemSprite 图像：

| 物品 ID | 原始图像 |
| --- | --- |
| `minecraft:white_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_white-cushion.png?00e73) |
| `minecraft:orange_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_orange-cushion.png?9d15d) |
| `minecraft:magenta_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_magenta-cushion.png?9d15d) |
| `minecraft:light_blue_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_light-blue-cushion.png?55cc6) |
| `minecraft:yellow_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_yellow-cushion.png?c8d6f) |
| `minecraft:lime_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_lime-cushion.png?9d15d) |
| `minecraft:pink_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_pink-cushion.png?00e73) |
| `minecraft:gray_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_gray-cushion.png?cc341) |
| `minecraft:light_gray_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_light-gray-cushion.png?9d15d) |
| `minecraft:cyan_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_cyan-cushion.png?55cc6) |
| `minecraft:purple_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_purple-cushion.png?00e73) |
| `minecraft:blue_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_blue-cushion.png?c39d0) |
| `minecraft:brown_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_brown-cushion.png?c2f8f) |
| `minecraft:green_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_green-cushion.png?55cc6) |
| `minecraft:red_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_red-cushion.png?00e73) |
| `minecraft:black_cushion` | [原图](https://zh.minecraft.wiki/images/ItemSprite_black-cushion.png?c39d0) |

## 版权说明

[Minecraft Wiki 文件页](https://zh.minecraft.wiki/w/File:BlockSprite_red-poplar-leaves.png) 将上述游戏图标标注为 Mojang Studios 著作权内容，不属于 Wiki 文本的 CC 许可协议，也不属于本仓库的 MIT 开源许可范围。后续新增或替换第三方图标时，请先核对其使用许可并同步更新本文件。
