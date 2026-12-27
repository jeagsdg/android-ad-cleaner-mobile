# 第三方来源与许可证

## android-ad-cleaner

MIT，固定提交 `19bb74fbefece01763f713c3c26220f63659ed87`。仓库保留相关机型的 37 份参考脚本、`channel_policy.py`、`fast.py`、`row.py` 和恢复说明。净屏将相关营销通知策略、目标状态检查和设置导航改写为 Android 原生执行流程。生成入口为 `tools/import_rules.py` 与 `tools/curate_routes.py`。 [上游源码](https://github.com/rddmwmddr/android-ad-cleaner/tree/19bb74fbefece01763f713c3c26220f63659ed87)

许可原文保存在 [vendor/android-ad-cleaner/LICENSE](vendor/android-ad-cleaner/LICENSE)，也作为 [upstream-license.txt](app/src/main/assets/upstream-license.txt) 随应用分发。

保留的[还原说明](vendor/android-ad-cleaner/docs/05-还原.md)面向上游电脑工具。文中指向开发者模式和机型清单的三个入口由净屏补充，链接到同一固定版本的上游文档。在手机上撤回净屏的改动，可直接查看首页的「改动记录与恢复」。

## ganlinte/GKD-subscription

MIT，Copyright (c) 2024 ganlinte。固定订阅 v72，提交 `4746d192b4c57a4b62ed92a7f5deaf79e64fa811`，源文件 SHA-256 为 `5624137f8c70566a8dc985990dd18571600efa1c76129734703533ca5ee71c23`。`tools/import_splash.py` 和 `tools/import_popup_ads.py` 将其中可表达的条件转换为净屏的开屏和应用内候选，保留应用范围和相关上下文。 [固定版本源文件](https://github.com/ganlinte/GKD-subscription/blob/4746d192b4c57a4b62ed92a7f5deaf79e64fa811/dist/ganlin_gkd.json5)

许可原文保存在 [vendor/gkd-splash-reference/LICENSE](vendor/gkd-splash-reference/LICENSE)，也作为 [splash-license.txt](app/src/main/assets/splash-license.txt) 随应用分发。

## 公开控件快照

净屏依据公开 Android 无障碍快照与公开安装包的布局独立编写部分规则。仓库与 APK 保留选中的控件条件、证据链接、应用版本和源文件 SHA-256。 [开屏样本](vendor/gkd-splash-reference/startup-samples.json) · [应用内样本](vendor/gkd-splash-reference/popup-samples.json)

## Block List Project

Unlicense，固定提交 `ee3bdbaddf49c756cf3340bb2e6a9dee5282d1c6`。网络过滤的域名资产由 `tools/import_dns.py` 生成。[dns-source.json](app/src/main/assets/dns-source.json) 记录来源和哈希，许可原文随应用分发为 [dns-license.txt](app/src/main/assets/dns-license.txt)。 [上游域名列表](https://github.com/blocklistproject/Lists/blob/ee3bdbaddf49c756cf3340bb2e6a9dee5282d1c6/ads.txt)

3.5.0 新增适配的公开快照索引来自 [Lin-arm 订阅 v659](https://github.com/Lin-arm/GKD_subscription/blob/b5cab57bea2b94467fb416941a347575804d48ac/dist/gkd.json5)。净屏按快照中的可点击控件、页面与上下文独立编写[限定条件](vendor/gkd-splash-reference/reviewed-350.json)，只记录用于复核的版本、链接、节点号和文件摘要，不分发原始快照、原订阅代码或图片。

4.0 使用公开索引定位样本，并依据可读取的原生控件、广告标记与结构独立编写[判定条件](vendor/gkd-splash-reference/reviewed-360.json)。感谢 GKD 公开快照工具和订阅作者的工作。[索引来源与版本](vendor/gkd-splash-reference/公开快照来源.md)包括发行包与随附许可的区别。本仓库不发布这些新增来源的订阅原文、页面正文、图片或设备信息。

## SDK 候选与结构回放

[SDK 候选](vendor/gkd-splash-reference/sdk-coverage.json)引用 Aurora Gori Savellini 的 [Android Tracking SDKs Pipeline 数据集](https://zenodo.org/records/20315589)，MIT，Copyright (c) 2026 Aurora Gori Savellini。[许可原文](vendor/sdk-evidence/LICENSE.txt)。源 CSV 的 MD5 为 `68b799c9de11870a0e690bf8d760ae75`。筛选依据为记录中包含 Advertising，SDK 名称含 Google AdMob 且包路径证据相符。不同字段是独立集合，不按数组下标拼接。控件结构依据[单独的公开插屏按钮样本](https://i.gkd.li/i/17058992)核对。

[MobileViews](https://huggingface.co/datasets/mllmTeam/MobileViews/tree/c734715eb90a8f3ac0c80973f93ee63950e5a8c8) 的脱敏结构仅用于本地回放检验。仓库只提供聚合结果。

## 可选的视觉辅助

4.0 的[识别模型](0-update/exit-vision-v2.json)只包含固定架构使用的浮点权重与标签表。训练使用本地绘制的界面文字、图标和合成干扰，没有使用用户的页面或截图。字体文件不随包分发。[训练脚本](tools/train_exit_reader.py) · [相似词强化](tools/refine_reader.py)

[识别包](0-update/exit-vision-v1.json)由本机渲染的 Noto Sans SC 常规和粗体生成，保留四个按钮词各两份 20 × 10 的灰度特征。字体由 Noto 项目按 SIL Open Font License 1.1 发布，项目不分发字体文件。[字体项目](https://github.com/notofonts/noto-cjk) · [复现脚本](tools/build_exit_templates.py)

## 实现参考

净屏使用独立的规则存储、匹配和执行流程。公开资料用于核对无障碍匹配行为。 [无障碍匹配原理](https://www.cnblogs.com/Cl0ud/p/17684204.html)

支持作者页面的赞赏图片经授权随本项目分发。派生版本发布时请替换或移除。
