#!/system/bin/sh
# 一次性同步：把 /data/adb/a2dpfix_desired 写进设置进程的 SharedPreferences。
# App 的 su 在 app 的 mount namespace 里看不到设置进程的目录，所以由 App 用
# nsenter -t 1 -m 调用本脚本，在 init 的 namespace 里执行。
# 只动 desired 那一行，其它键（比如 hook 写的 hooked_at）原样保留。
DESIRED=/data/adb/a2dpfix_desired
SP_DE=/data/user_de/0/com.android.settings/shared_prefs/a2dpfix.xml
SP_CE=/data/data/com.android.settings/shared_prefs/a2dpfix.xml

v=$(cat "$DESIRED" 2>/dev/null)
case "$v" in
    true|false) ;;
    *) exit 0 ;;
esac

f="$SP_DE"
[ -f "$f" ] || f="$SP_CE"
[ -f "$f" ] || f="$SP_DE"

sv=$(sed -n 's/.*name="desired" value="\([a-z]*\)".*/\1/p' "$f" 2>/dev/null | head -1)
[ "$sv" = "$v" ] && exit 0

if [ -f "$f" ] && grep -q 'name="desired"' "$f" 2>/dev/null; then
    sed -i "s|name=\"desired\" value=\"[a-z]*\"|name=\"desired\" value=\"$v\"|" "$f" 2>/dev/null
else
    # 文件不存在或还没有 desired 行：重建，但把 hooked_at 一起带回来
    hk=$(sed -n 's/.*name="hooked_at" value="\([0-9]*\)".*/\1/p' "$f" 2>/dev/null | head -1)
    if [ -n "$hk" ]; then
        printf '%s\n' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>' '<map>' \
            "    <boolean name=\"desired\" value=\"$v\" />" \
            "    <long name=\"hooked_at\" value=\"$hk\" />" '</map>' > "$f" 2>/dev/null || exit 1
    else
        printf '%s\n' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>' '<map>' \
            "    <boolean name=\"desired\" value=\"$v\" />" '</map>' > "$f" 2>/dev/null || exit 1
    fi
fi
chown 1000:1000 "$f" 2>/dev/null
chmod 660 "$f" 2>/dev/null
echo "synced $v" > /data/adb/a2dpfix_sync.log 2>/dev/null
