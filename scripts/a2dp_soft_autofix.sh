#!/system/bin/sh
# A2DP 软编自愈 + 对齐（3.0.305 专用，root）
# 放 /data/adb/service.d/ 并 chmod 755
#
# 用途：
# 1. 纠漂移：开机时 persist.bluetooth.a2dp_offload.disabled 会被重置为 0，
#    这里按「用户意图」写回去（意图=软编 → 1；意图=offload → 保持 0）。
# 2. 软编方向立即生效：属性 / 音频策略（audioserver）/ 蓝牙栈（A2dpOffloadEnabled）
#    必须一致，用户拨向软编后由这里重启服务对齐。
# 3. 同步用户意图：App 的 su 运行在 app 的 mount namespace 里，
#    看不到 /data/user_de/0/com.android.settings/，所以意图走
#    /data/adb/a2dpfix_desired 中转，由这里写进设置进程自己的 SharedPreferences。
#
# 重要：offload 方向绝不重启服务。
# 运行中重启蓝牙会把 ADSP 的 A2DP 状态机搞乱（实测：直接没声音，切回软编才恢复），
# 所以 offload 只能靠用户重启手机生效（开机时 DSP 干净启动）。这条路径由 MIUI 的
# 「要重启设备吗」弹窗提醒用户，模块不吞那个弹窗。
#
# 停止：删掉本文件并重启手机

SP_DE=/data/user_de/0/com.android.settings/shared_prefs/a2dpfix.xml
SP_CE=/data/data/com.android.settings/shared_prefs/a2dpfix.xml
STATE=/data/adb/a2dpfix_applied
DESIRED=/data/adb/a2dpfix_desired
PIDFILE=/data/adb/a2dpfix.pid
FAILCNT=/data/adb/a2dpfix_failcnt
ACTLOG=/data/adb/a2dpfix_lastact

# 记下自己的 PID：App 靠它判断脚本在不在跑，部署时也靠它杀旧实例
echo $$ > "$PIDFILE" 2>/dev/null

# 杀掉同一脚本的旧实例，避免重复循环（$0 是脚本路径，$$ 排除自己）
for p in $(ps -A -o PID,ARGS 2>/dev/null | awk -v P="$0" '{for(i=2;i<=NF;i++) if($i==P){print $1; break}}'); do
    [ "$p" != "$$" ] && kill -9 "$p" 2>/dev/null
done

# 当前意图：通过 DESIRED 文件优先，其次看设置进程的 SharedPreferences
# 返回 0 = 用户选了 offload
desired_is_offload() {
    if [ -f "$DESIRED" ]; then
        v=$(cat "$DESIRED" 2>/dev/null)
        case "$v" in
            false) return 0 ;;
            true) return 1 ;;
        esac
    fi
    for f in "$SP_DE" "$SP_CE"; do
        if [ -f "$f" ] && grep -q 'name="desired" value="false"' "$f"; then
            return 0
        fi
    done
    return 1
}

# 把「用户意图」在两个地方对齐：
#   /data/adb/a2dpfix_desired  —— App 写的（App 看不到设置进程的目录）
#   设置进程的 SharedPreferences —— 模块读的
# 谁更新用谁：App 写的时间新就同步进 SP；设置里拨开关的时间新就回写 DESIRED。
sync_intent() {
    [ -f "$DESIRED" ] || return 0
    f="$SP_DE"
    [ -f "$f" ] || f="$SP_CE"
    [ -f "$f" ] || f="$SP_DE"   # 两个都没有就用 DE 路径建出来
    [ -d "$(dirname "$f")" ] || return 0
    dv=$(cat "$DESIRED" 2>/dev/null)
    case "$dv" in true|false) ;; *) return 0 ;; esac
    sv=$(sed -n 's/.*name="desired" value="\([a-z]*\)".*/\1/p' "$f" 2>/dev/null | head -1)
    dm=$(stat -c %Y "$DESIRED" 2>/dev/null)
    sm=$(stat -c %Y "$f" 2>/dev/null)
    echo "sync: f=$f dv=$dv sv=$sv dm=$dm sm=$sm" > /data/adb/a2dpfix_sync.log 2>/dev/null
    [ "$dv" = "$sv" ] && return 0
    if [ -z "$sv" ] || { [ -n "$dm" ] && [ -n "$sm" ] && [ "$dm" -gt "$sm" ]; }; then
        # App 刚写的 → 写进 SharedPreferences（模块读这里）
        # 只动 desired 那一行，别把模块写的 hooked_at 冲掉
        if [ -f "$f" ] && grep -q 'name="desired"' "$f" 2>/dev/null; then
            sed -i "s|name=\"desired\" value=\"[a-z]*\"|name=\"desired\" value=\"$dv\"|" "$f" 2>/dev/null || return 0
        else
            hk=$(sed -n 's/.*name="hooked_at" value="\([0-9]*\)".*/\1/p' "$f" 2>/dev/null | head -1)
            if [ -n "$hk" ]; then
                printf '%s\n' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>' '<map>' \
                    "    <boolean name=\"desired\" value=\"$dv\" />" \
                    "    <long name=\"hooked_at\" value=\"$hk\" />" '</map>' > "$f" 2>/dev/null || return 0
            else
                printf '%s\n' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>' '<map>' \
                    "    <boolean name=\"desired\" value=\"$dv\" />" '</map>' > "$f" 2>/dev/null || return 0
            fi
        fi
        chown 1000:1000 "$f" 2>/dev/null
        chmod 660 "$f" 2>/dev/null
    else
        # 用户是在设置里拨的开关 → 回写到中转文件，App 才知道现在的选择
        echo "$sv" > "$DESIRED" 2>/dev/null
    fi
}

while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done

# 等音频/蓝牙服务自然启动
sleep 10
sync_intent

# 每次开机都当作状态未知：STATE 文件跨重启保留，若上次已是软编、开机后属性
# 又恰好已经是 1，cur==want && prev==want 会让脚本以为已对齐而跳过重启，
# 可音频/蓝牙其实是按 offload 起起来的。所以开机后第一轮强制对齐一次。
prev=""
# 上次开机留下的失败计数不带过来，免得开机就躺平
echo 0 > "$FAILCNT" 2>/dev/null
# 开机后头 2 分钟 10 秒一轮（等服务稳定、完成首次对齐），之后 60 秒一轮，减少唤醒省电
fast=0

while true; do
    sync_intent

    # 把模块写进设置进程的 hooked_at 同步出来：App 看不到那个目录，只能读 /data/adb
    for f in "$SP_DE" "$SP_CE"; do
        if [ -f "$f" ]; then
            hk=$(sed -n 's/.*name="hooked_at" value="\([0-9]*\)".*/\1/p' "$f" 2>/dev/null | head -1)
            [ -n "$hk" ] && echo "$hk" > /data/adb/a2dpfix_hooked_at 2>/dev/null
            break
        fi
    done

    want=1
    if desired_is_offload; then
        want=0
    fi

    cur=$(getprop persist.bluetooth.a2dp_offload.disabled)
    # 系统开机可能把属性写成 "false"，我们自己写的是 "0"，语义相同，先归一化
    case "$cur" in
        1|true) cur_norm=1 ;;
        *) cur_norm=0 ;;
    esac
    act=0

    if [ "$cur_norm" != "$want" ]; then
        # 属性被重置了（开机 / 打开开发者选项页面 / 别人改过）→ 写回去
        setprop persist.bluetooth.a2dp_offload.disabled "$want"
        act=1
    elif [ "$prev" != "$want" ]; then
        # 属性已经对了，但服务还按旧模式跑（用户刚拨了开关）→ 需要对齐
        act=1
    fi

    if [ "$act" = "1" ]; then
        if [ "$want" = "1" ]; then
            # 只往软编方向重启：这条路径安全
            # 但有些机型（没装 LSPosed、或系统版本不对）不认这个属性，
            # 写完马上被改回来。那种情况下每轮都 kill 服务会变成「一直重启蓝牙」。
            # 所以：两次重启至少隔 30 秒；连续失败 3 次就彻底停手。
            fails=$(cat "$FAILCNT" 2>/dev/null || echo 0)
            now=$(date +%s)
            lastact=$(cat "$ACTLOG" 2>/dev/null || echo 0)
            if [ "$fails" -ge 3 ]; then
                echo "align rejected by system, stopped (LSPosed not working?)" > /data/adb/a2dpfix_last 2>/dev/null
            elif [ $((now - lastact)) -ge 30 ]; then
                killall audioserver 2>/dev/null
                killall com.android.bluetooth 2>/dev/null
                echo "$now" > "$ACTLOG" 2>/dev/null
                sleep 2
                re=$(getprop persist.bluetooth.a2dp_offload.disabled)
                case "$re" in
                    1|true) echo 0 > "$FAILCNT" 2>/dev/null ;;
                    *) echo $((fails + 1)) > "$FAILCNT" 2>/dev/null ;;
                esac
                echo "soft: restarted audio/bluetooth" > /data/adb/a2dpfix_last 2>/dev/null
            fi
        else
            # 往 offload 方向：只记录，不重启，等用户重启手机
            echo "offload: marked, waiting for reboot" > /data/adb/a2dpfix_last 2>/dev/null
        fi
        echo "$want" > "$STATE"
    fi

    prev="$want"
    if [ "$fast" -lt 12 ]; then
        fast=$((fast + 1))
        sleep 10
    else
        sleep 60
    fi
done
