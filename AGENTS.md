# AGENTS.md

本仓库的 agent 约定与 [CLAUDE.md](CLAUDE.md) 完全一致，**以 CLAUDE.md 为准**，
这里只做入口，不重复内容（重复两份必然会漂移）。

动手前至少读：

1. [CLAUDE.md](CLAUDE.md) —— 架构、不许破坏的不变量、环境坑、兰大与流体云的实测事实
2. 全局 `DESIGN.md` 和设计库 coloros-ui-kit —— 界面的唯一设计来源；[docs/设计规范.md](docs/设计规范.md) 只写本项目的覆盖
3. [设计需求.md](设计需求.md) —— 产品需求原文（只读，不要修改）

最容易犯的三个错，先记住：

- 自己再写一套周次 / 单双周判断（只能用 `ActiveSessionResolver`）
- 把兰大相关的字符串或页面结构带出 `provider/lzu`
- 同步时覆盖用户改过的显示名 / 颜色 / 备注 / 隐藏状态
