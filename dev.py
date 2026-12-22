#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
内部开发版：改动先出 dev 号给人验收，验收过了才转成正版号。

用法（项目根目录）：
    python dev.py                  # 构建当前内部开发版（同一 dev 号内重构建只涨 versionCode）
    python dev.py --next           # 开始下一批改动：开发号进一位（dev.0.1 → dev.0.2，历史开发号不复用）
    python dev.py --dry-run        # 只打印将写入的版本号，不改文件、不编译
    python dev.py --promote X.Y.Z  # 验收通过：写入正式版本号并走 release.py 归档 / 打 tag

规则：
- dev.0.N 不是 SemVer 版本号：不写 CHANGELOG、不打 tag、不进正式存档、不动 README 的版本号
- 包名（applicationId）与 SharedPreferences 不变，可直接覆盖安装，保留登录态与任务
- versionCode 与正式版共用同一条单调递增序列：每构建一次 +1，转正时取下一个号
- 正式版本号按《版本号更替准则》：新增功能 MINOR、修缺陷 PATCH、破坏性变更 MAJOR
"""
import os
import re
import shutil
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
ANDROID = os.path.join(ROOT, "android")
GRADLE_FILE = os.path.join(ANDROID, "app", "build.gradle.kts")
APK = os.path.join(ANDROID, "app", "build", "outputs", "apk", "release", "app-release.apk")
DEV_DIR = os.path.join(ROOT, "versions", "dev")
CHANGELOG_KT = os.path.join(ANDROID, "app", "src", "main", "java", "com", "evilflower", "bilisave", "ui", "Changelog.kt")

sys.path.insert(0, ROOT)
import release  # noqa: E402


def read_ver():
    s = open(GRADLE_FILE, encoding="utf-8").read()
    vc = int(re.search(r"versionCode\s*=\s*(\d+)", s).group(1))
    vn = re.search(r'versionName\s*=\s*"([^"]+)"', s).group(1)
    return vc, vn


def write_ver(vc, vn):
    s = open(GRADLE_FILE, encoding="utf-8").read()
    s = re.sub(r"versionCode\s*=\s*\d+", "versionCode = %d" % vc, s)
    s = re.sub(r'versionName\s*=\s*"[^"]+"', 'versionName = "%s"' % vn, s)
    open(GRADLE_FILE, "w", encoding="utf-8").write(s)


def max_dev_num():
    """已经构建过的最大内部开发号（历史开发号单调递增、作废不复用）"""
    mx = 0
    if os.path.isdir(DEV_DIR):
        for name in os.listdir(DEV_DIR):
            m = re.match(r"bili-saver-dev\.0\.(\d+)-vc\d+\.apk$", name)
            if m:
                mx = max(mx, int(m.group(1)))
    return mx


def cmd_dev(next_batch=False, dry=False):
    vc, vn = read_ver()
    m = re.match(r"dev\.0\.(\d+)$", vn)
    if m:
        n = int(m.group(1)) + (1 if next_batch else 0)
    else:
        # 正式版之后开始新的开发周期：接着历史最大开发号继续，不回到 1
        n = max_dev_num() + 1
    new_vc, new_vn = vc + 1, "dev.0.%d" % n
    print("内部开发版: %s (vc%d) → %s (vc%d)" % (vn, vc, new_vn, new_vc))
    if dry:
        return
    write_ver(new_vc, new_vn)
    try:
        release.build()
        if not os.path.exists(APK):
            raise SystemExit("没找到 APK: " + APK)
    except SystemExit:
        write_ver(vc, vn)          # 构建失败：回滚版本号，不白耗开发号
        raise
    os.makedirs(DEV_DIR, exist_ok=True)
    dst = os.path.join(DEV_DIR, "bili-saver-%s-vc%d.apk" % (new_vn, new_vc))
    shutil.copy2(APK, dst)
    print("开发版 APK:", dst)
    print("安装: adb install -r \"%s\"" % dst)
    print("（验收通过后：写好 CHANGELOG 条目，再执行 python dev.py --promote X.Y.Z）")


def cmd_promote(target, dry=False):
    if not re.match(r"^\d+\.\d+\.\d+$", target):
        sys.exit("正式版本号必须是 X.Y.Z 形式（SemVer），例如 1.1.0")
    vc, vn = read_ver()
    if not re.match(r"dev\.\d+\.\d+$", vn):
        sys.exit("当前 versionName 是 %s，不是内部开发版，没有可转正的改动" % vn)
    idx = open(CHANGELOG_KT, encoding="utf-8").read()
    if not re.search(r'ChangelogEntry\(\s*"%s"' % re.escape(target), idx):
        sys.exit("Changelog.kt 的 CHANGELOG 还没有 v%s 条目：先把本轮改动写进更新日志再转正" % target)
    new_vc = vc + 1
    print("转正: %s (vc%d) → v%s (vc%d)" % (vn, vc, target, new_vc))
    if dry:
        return
    write_ver(new_vc, target)
    release.main()


def main():
    args = sys.argv[1:]
    dry = "--dry-run" in args
    if args and args[0] == "--promote":
        if len(args) < 2:
            sys.exit("用法: python dev.py --promote X.Y.Z")
        cmd_promote(args[1], dry=dry)
    else:
        cmd_dev(next_batch=("--next" in args), dry=dry)


if __name__ == "__main__":
    main()
