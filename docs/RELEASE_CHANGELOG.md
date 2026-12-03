# 统一双语发布日志

每项变更新增一个唯一文件 `docs/changes/YYYYMMDD-topic.json`：

```json
{"category":"fix","zh":"具体修复内容","en":"Specific fix"}
```

分类：feature、fix、performance、ui、compatibility、release。每条应真实、可公开、双语，不能把计划或 CI 通过描述为实机功能生效。已发行片段不得编辑或删除。持续维护 docs/lsposed 双语说明。

手动 Signed Release APK 自动查询上一公开正式版 tag，并在私有源码历史确定对应基线；若源 tag 缺失，停止并恢复真实 tag，不猜测基线。读取新增片段，按分类汇总中英文、上一版本、提交数、升级说明及固定证书。公开 release 正文和 CHANGELOG.md 共用同一文本；latest.json 和 latest-lsposed.json 同步 notes，过长时在 32 KiB 内提供预览及完整版本链接；LSPosed 同步读取公开正文。私有 release 镜像也使用同一正文。完整逐条 Git log 仅放入私有 Actions artifact，不随 APK 公开。

已经发布的 APK 和 JSON 不覆盖；历史版本不自动补写。旧 App 可能只显示前 1200 字，新的 App 增大预览长度，并打开对应 release 的完整日志。此流程不更改包名、证书、版本码规则或 Hook。

测试：`python3 -m unittest discover -s tools -p test_release_notes.py -v`。Release 构建自动执行测试。官方同步独立执行，不需要重新编译。

发布前写入并校验私有源码 tag；即使可选的私人 Release 镜像失败，下一次发布仍有正确基线。官方同步对新版本额外校验并上传同一个 CHANGELOG.md；历史 release.29 没有该资产，仍可同步，不修改既有已公开文件。
