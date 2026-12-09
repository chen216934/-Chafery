# Chafery · 自由锻造

> **这是开源精简版**：去掉了寒霜月华剑、月髓 / 天外玄铁、星落套联动等专属内容，
> 保留完整的铁砧锻造、材料镀层、属性槽、灵材部位分类、去魔石与二段跳。
> 采用 **GNU GPL v3** 发布（见 `LICENSE`）。

一个给 **Minecraft Paper 1.20.1** 用的"自由锻造"插件：自己搭铁砧工位，
把材料一个个敲进装备里，属性、槽位、负重都按你的组合算。

和 [Quench](https://github.com/chen216934/Quench) 是姊妹插件：
Quench 是"领一炉、敲一把剑"的玩法，Chafery 是"随便什么装备都能改"的工坊。两者互不依赖。

## 玩法

- **铸造**：材料凑齐配方 → 敲出成品（零件 / 装备）。
- **镀层**：成品 + 材料 → 把材料那点属性敲上去，占 1 个属性槽（同一材料重复镀会叠加）。
- **修复**：磨损的装备 + 它自己的基底材料 → 每锤回一段耐久。
- **属性槽**：基础 3 格；只有「玄龙之冠」能再扩 1 格（每件一次，剑不能扩）。
- **灵材部位分类（硬限制）**：每条灵材只认一个部位（头 / 胸 / 腿 / 靴 / 剑 / 通用），
  镀错部位铁砧直接拒 —— 夜视只上头、迅捷只上靴、反伤只上腿。
- **去魔石**：把除基底以外的灵材全部洗掉，附魔和 NBT 不动。
- **越界回收**：占格超上限的历史装备，进服 / 换手 / 开容器时自动从末尾回收。

## 环境

- Paper **1.20.1**（`api-version: 1.20`）
- Java 17
- 不需要前置插件（可选配合 Quench）

## 构建

```bash
# 需要 paper-api-1.20.1-R0.1-SNAPSHOT.jar 在 libs/ 里
javac --release 17 -encoding UTF-8 -nowarn -proc:none \
      -cp "libs/*" -d out @sources.txt
jar --create --file Chafery-0.1.2-lite.jar -C out .
```

（也可以用仓库里的 `pom.xml`：`mvn package`。）

## 安装

`Chafery-0.1.2-lite.jar` 放进 `plugins/`，重启即可；`plugins/Chafery/config.yml` 会自动生成。

> 和完整版**只能装一个**（插件名相同）。

## 命令 / 权限

| 命令 | 说明 | 权限 |
|---|---|---|
| `/chafery status` | 看加载状态（材料 / 灵材 / 配方数） | `chafery.admin` |
| `/chafery reload` | 重载配置 | `chafery.admin` |
| `/chafery give <材料/锤子>` | 发一件材料或锤子给自己 | `chafery.admin` |
| `/chafery selftest` | 跑一遍自测（150+ 项） | `chafery.admin` |

别名：`/cf`

## 许可

Copyright (C) 2026 SkyLegacy

本程序是自由软件：你可以再分发、修改，遵循 **GNU 通用公共许可证第 3 版**（或你选择的任何更新版本）。
本程序**没有任何担保**。详见 [`LICENSE`](LICENSE)。