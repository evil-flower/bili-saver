#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
一键发版：编译 → 归档 APK → 写版本说明。

用法（在项目根目录）：
    python release.py

做的事：
1. 从 android/app/build.gradle 读 versionName / versionCode
2. 调 gradle assembleRelease（用本地 keystore 签名）
3. 把 APK 复制到 versions/ 和 桌面「bili-saver-版本存档」/
4. 把新版本补进 版本说明.md 的表格（已存在就跳过）
5. 同时刷新桌面上的「bili-saver.apk」（最新版，方便直接装）

改版本号仍然只改两处：build.gradle + index.html 的 CHANGELOG。
"""
import os
import re
import shutil
import subprocess
import sys
from datetime import date

ROOT = os.path.dirname(os.path.abspath(__file__))
ANDROID = os.path.join(ROOT, "android")
GRADLE = r"C:\AndroidDev\gradle\gradle\gradle-9.6.1\gradle-9.6.1\bin\gradle.bat"
SDK = r"C:\android-sdk"


def _find_jdk():
    """JDK 位置可能变（C:\\AndroidDev\\jdk-21 被挪走过），按候选顺序找可用的"""
    cands = [r"C:\AndroidDev\jdk-21", os.environ.get("JAVA_HOME", "")]
    base = os.path.join(os.path.expanduser("~"), ".workbuddy", "binaries", "jdk")
    if os.path.isdir(base):
        for n in sorted(os.listdir(base), reverse=True):
            if n.lower().startswith("jdk-21"):
                cands.append(os.path.join(base, n))
    for c in cands:
        if c and os.path.isfile(os.path.join(c, "bin", "java.exe")):
            return c
    sys.exit("找不到可用的 JDK 21（试过 C:\\AndroidDev\\jdk-21 与 ~/.workbuddy/binaries/jdk）")


JDK = _find_jdk()
APK = os.path.join(ANDROID, "app", "build", "outputs", "apk", "release", "app-release.apk")
LOCAL_VER = os.path.join(ROOT, "versions")
DESKTOP_VER = os.path.join(os.path.expanduser("~"), "Desktop", "bili-saver-版本存档")
DESKTOP_LATEST = os.path.join(os.path.expanduser("~"), "Desktop", "bili-saver.apk")
MANIFEST = "版本说明.md"


def read_version():
    p = os.path.join(ANDROID, "app", "build.gradle.kts")
    s = open(p, encoding="utf-8").read()
    vc = re.search(r"versionCode\s*=\s*(\d+)", s)
    vn = re.search(r'versionName\s*=\s*"([^"]+)"', s)
    if not vc or not vn:
        sys.exit("读不到 versionCode / versionName，检查 app/build.gradle.kts")
    return vn.group(1), int(vc.group(1))


def changelog_items(version):
    """从 ui/Changelog.kt 的 CHANGELOG 里抠出该版本的条目"""
    p = os.path.join(ANDROID, "app", "src", "main", "java", "com", "evilflower", "bilisave", "ui", "Changelog.kt")
    s = open(p, encoding="utf-8").read()
    m = re.search(
        r'ChangelogEntry\(\s*"%s"\s*,\s*"[^"]*"\s*,\s*listOf\((.*?)\)\s*,?\s*\)' % re.escape(version),
        s, re.S)
    if not m:
        return []
    return [x.replace('\\"', '"') for x in re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(1))]


def build():
    env = dict(os.environ)
    env["JAVA_HOME"] = JDK
    env["ANDROID_HOME"] = SDK
    env["ANDROID_SDK_ROOT"] = SDK
    kp = os.path.join(ANDROID, "keystore.properties")
    if os.path.isfile(kp) and not env.get("BILI_SAVER_SIGNING_PROPERTIES"):
        env["BILI_SAVER_SIGNING_PROPERTIES"] = kp
    print(">>> gradle assembleRelease …")
    r = subprocess.run(["cmd", "/c", GRADLE, ":app:assembleRelease", "--no-daemon"],
                       cwd=ANDROID, env=env, capture_output=True, text=True,
                       encoding="utf-8", errors="ignore")
    ok = "BUILD SUCCESSFUL" in (r.stdout or "")
    if not ok:
        print((r.stdout or "")[-3000:])
        print((r.stderr or "")[-2000:])
        sys.exit("编译失败")


def archive(version, code):
    name = "bili-saver-v%s-vc%d.apk" % (version, code)
    for d in (LOCAL_VER, DESKTOP_VER):
        os.makedirs(d, exist_ok=True)
        dst = os.path.join(d, name)
        shutil.copy2(APK, dst)
        print("归档:", dst)
    shutil.copy2(APK, DESKTOP_LATEST)
    print("最新版:", DESKTOP_LATEST)

    items = changelog_items(version)
    row = "| v%s | %d | %s | %s | `%s` |" % (
        version, code, date.today().isoformat(),
        "<br>".join(items) if items else "-", name)

    mpath = os.path.join(DESKTOP_VER, MANIFEST)
    if not os.path.exists(mpath):
        head = ("# bili-saver · 版本存档\n\n"
                "每个版本的安装包都放这里，装旧版直接点对应文件。\n\n"
                "| 版本 | versionCode | 日期 | 主要变更 | 文件 |\n"
                "|---|---|---|---|---|\n")
        open(mpath, "w", encoding="utf-8").write(head + row + "\n")
        print("已建版本说明:", mpath)
    else:
        txt = open(mpath, encoding="utf-8").read()
        if ("| v%s |" % version) in txt:
            print("版本说明里已有 v%s，跳过" % version)
        else:
            txt = txt.rstrip("\n") + "\n" + row + "\n"
            open(mpath, "w", encoding="utf-8").write(txt)
            print("已补进版本说明:", mpath)


def git_snapshot(version, code):
    """给源码打一个快照 + 标签，方便以后回滚（没初始化 git 就跳过）"""
    if not os.path.isdir(os.path.join(ROOT, ".git")):
        print("（没初始化 git，跳过源码快照）")
        return
    def run(*args):
        return subprocess.run(
            ["git", "-c", "user.name=bilisave-build", "-c", "user.email=bilisave@local"] + list(args),
            cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="ignore")

    run("add", "-A")
    r = run("commit", "-q", "-m", "v%s (versionCode %d)" % (version, code))
    out = (r.stdout or "") + (r.stderr or "")
    if r.returncode == 0:
        print("源码快照: v%s" % version)
    elif "nothing to commit" not in out:
        print("git commit 失败:", out[-300:])
    run("tag", "-f", "v%s" % version)
    print("已打标签: v%s" % version)


def main():
    version, code = read_version()
    print("版本 v%s (versionCode %d)" % (version, code))
    build()
    if not os.path.exists(APK):
        sys.exit("没找到 APK: " + APK)
    archive(version, code)
    git_snapshot(version, code)
    print("完成。")


if __name__ == "__main__":
    main()
