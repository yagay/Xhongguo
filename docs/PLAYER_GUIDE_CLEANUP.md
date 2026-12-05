# 播放器引导气泡清理

7.4.7.67 原始 APK classes18.dex 确认 ShortVideoCollectGuideConfigV721 的 enable 与九个整数字段、ShortVideoOutterCollectGuideEnablev721 的 enable；原生 RightViewAgencyProductDelegateImpl.f(int,int) 读取收藏引导配置。通过确认返回类型及完整字段/构造函数的专用配置访问器返回副本，不修改宿主共享配置或普通收藏操作。仅已确认的当前播放器页面启用。

classes17.dex 含 ImageSearchGuideHelper / ImageSearchTips show 等证据，但不能据此认定用户的播放器右上角气泡一定使用这些类。新增限定原生气泡类/资源名、已知文字、播放器页面及锚点的 PopupWindow 显示前拦截，以及已验证引导宿主的可逆隐藏。未识别的 Compose/Lynx 自绘气泡不盲目屏蔽。普通 Toast、收藏成功提示、长按菜单不拦截。

首页和全集各自默认关闭，沿用控件总开关、备份及预设。需要用实际正式版复现并验证日志；没有真机证据不宣称所有引导已覆盖。
