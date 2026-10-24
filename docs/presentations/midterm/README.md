# 蜗壳日程 · 余庆杯中期汇报

`main.tex` 是 2026 年 10 月中期汇报的幻灯片（16:9，35 页），内容对应 0.13.0。主题色换成了应用的苔绿（`DESIGN.md` 的 moss-shell `#1E4A3B`），中文用微软雅黑、西文用 Segoe UI，没有这两款字体时退回 ctex 默认字体。

- 编译：在本目录运行 `latexmk -xelatex main.tex`（或 `make`），需要 XeLaTeX。
- 截图：清单在 [SHOTS.md](SHOTS.md)。把图片按清单里的文件名放进 `figures/shots/`，重新编译即可替换占位框。
- 填写：封面的报告人和团队成员（`\author`）还是 `XXX`。

下面是模板原来的说明。

# 中国科学技术大学Beamer模板

本项目是基于 [thomasWeise/ustcSlides](https://github.com/thomasWeise/ustcSlides) 修改而来，加了几种不同的颜色主题。

科大官网上有与之对应的[USTC公用PPT模板](http://lswhw.ustc.edu.cn/public/inc/editer/attached/file/20181106/20181106152958_72346.zip)。

## 使用说明

主文件 `main.tex`， 使用 `xelatex` 引擎编译。

宏包使用了TikZ代码形式的背景文件（在子文件夹theme中），默认选项 `bluetheme` 是科大校徽的蓝色；此外 `ustcbeamer` 还内置了红色和黑色主题 `redtheme`、`blacktheme`。

## 自定义你的主题颜色

一旦在 `main.tex` 中载入 `ustcbeamer` 后使用了下述命令就会覆盖 `ustcbeamer` 指定的内置颜色选项，你可以设置自己喜欢的RGB色值：

`\definecolor{themecolor}{RGB}{0,150,150}` % 这是青色主题；

`\definecolor{themecolor}{rgb}{0,0.5,0.3}` % 这是深绿色主题；

注意小写rgb和大写RGB表示的色值相差255倍，即RGB{255,255,255}=rgb{1,1,1}；建议自定义的主题颜色选择偏深色。

## 宽高比设置

`ctexbeamer`文档类支持各种宽高比，但本模板只适配了 4:3 和 16:9 的宽高比背景。添加选项`aspectratio=169`或`aspectratio=43`可以更改宽高比，默认是 4:3。

## 下载地址

- GitHub Releases：https://github.com/ustctug/ustcbeamer/releases


欢迎同学们反馈其他问题。
