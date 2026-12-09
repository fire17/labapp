#!/bin/sh
# End-to-end test of labapp-link.py against fake_phone.py over a real iroh link (no device).
# Checks: pair, ping, first push sends, a second push with unchanged data sends NOTHING, a changed
# source sends exactly one more frame, the token never appears in output, the store is 0700/0600.
set -u
PY=/Library/Frameworks/Python.framework/Versions/3.12/bin/python3
D=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d /tmp/labapp-selftest.XXXXXX)
export LABAPP_HOME="$T/home" LABAPP_APIPLAN_DIR="$T/apiplan" LABAPP_CSHIP_DIR="$T/cship"
mkdir -p "$LABAPP_CSHIP_DIR"   # frozen copy of live sessions, so the test is deterministic
for f in $(ls -t "$HOME/.cship/live/"*.json | head -5); do cp "$f" "$LABAPP_CSHIP_DIR/"; done
G=agent:selftest
pass=0; fail=0
ok()  { pass=$((pass+1)); echo "PASS $1"; }
bad() { fail=$((fail+1)); echo "FAIL $1"; }

# a private copy of the APIPlan state so the test can change it without touching the real one
mkdir -p "$LABAPP_APIPLAN_DIR"
cp "$HOME/.apiplan/pool-state.json" "$LABAPP_APIPLAN_DIR/"
tail -n 3000 "$HOME/.apiplan/poll-history.jsonl" > "$LABAPP_APIPLAN_DIR/poll-history.jsonl"
: > "$LABAPP_APIPLAN_DIR/usage-ledger.jsonl"

$PY "$D/fake_phone.py" --info "$T/info.json" --store "$T/phone" > "$T/phone.log" 2>&1 &
PH=$!
trap 'kill $PH 2>/dev/null; rm -rf "$T"' EXIT
i=0; while [ ! -s "$T/info.json" ] && [ $i -lt 100 ]; do sleep 0.2; i=$((i+1)); done
[ -s "$T/info.json" ] || { echo "FAIL fake phone did not start"; cat "$T/phone.log"; exit 1; }
LINE=$($PY -c "import json;print(json.load(open('$T/info.json'))['line'])")
export LABAPP_DIRECT=$($PY -c "import json;print(','.join(json.load(open('$T/info.json'))['direct']))")

$PY "$D/labapp-link.py" pair "$LINE" --genie $G > "$T/out" 2>&1 && grep -q '^paired' "$T/out" && ok pair || { bad pair; cat "$T/out"; }
$PY "$D/labapp-link.py" ping --genie $G > "$T/out" 2>&1 && grep -q '"app": "labapp"' "$T/out" && ok ping || { bad ping; cat "$T/out"; }

$PY "$D/labapp-link.py" push --genie $G > "$T/out" 2>&1 && grep -q '^sent seq 1' "$T/out" && ok "first push sends seq 1" || { bad "first push"; cat "$T/out"; }
n1=$(grep -c '"snapshot"' "$T/phone/frames.jsonl")
$PY "$D/labapp-link.py" push --genie $G > "$T/out" 2>&1 && grep -q '^unchanged' "$T/out" && ok "unchanged data: no send" || { bad "unchanged"; cat "$T/out"; }
n2=$(grep -c '"snapshot"' "$T/phone/frames.jsonl")
[ "$n1" = 1 ] && [ "$n2" = 1 ] && ok "phone saw exactly 1 snapshot frame" || bad "frame count n1=$n1 n2=$n2"

# a working session ticks its cost up by a few cents and rewrites its file: must NOT send
F=$(ls "$LABAPP_CSHIP_DIR"/*.json | head -1)
$PY - "$F" <<'EOF'
import json,sys,time
p=sys.argv[1]; d=json.load(open(p)); c=d.setdefault('cost',{})
c['total_cost_usd']=float(c.get('total_cost_usd') or 0)+0.07; d['_captured_at']=int(time.time())
json.dump(d,open(p,'w'))
EOF
$PY "$D/labapp-link.py" push --genie $G > "$T/out" 2>&1 && grep -q '^unchanged' "$T/out" && ok "session cost +\$0.07: no send" || { bad "cost jitter sent"; cat "$T/out"; }

# change the source: active account's weekly % moves
$PY - "$LABAPP_APIPLAN_DIR/pool-state.json" <<'EOF'
import json,sys
p=sys.argv[1]; s=json.load(open(p)); a=s['providers']['anthropic']
a['usage'][a['active']]['seven_day']=(a['usage'][a['active']].get('seven_day') or 0)+1
json.dump(s,open(p,'w'))
EOF
$PY "$D/labapp-link.py" push --genie $G > "$T/out" 2>&1 && grep -q '^sent seq 2' "$T/out" && ok "changed data: sends seq 2" || { bad "changed"; cat "$T/out"; }
n3=$(grep -c '"snapshot"' "$T/phone/frames.jsonl")
[ "$n3" = 2 ] && ok "phone saw exactly 2 snapshot frames" || bad "frame count n3=$n3"
[ -s "$T/phone/snap-2.json" ] && ok "phone stored seq 2" || bad "seq 2 not stored"

TOK=$($PY -c "import json;print(json.load(open('$LABAPP_HOME/agent_selftest/config.json'))['token'])")
if grep -rqF "$TOK" "$T/out" "$T/phone.log"; then bad "token leaked to output"; else ok "token never printed"; fi
m1=$(stat -f %Lp "$LABAPP_HOME/agent_selftest"); m2=$(stat -f %Lp "$LABAPP_HOME/agent_selftest/config.json")
[ "$m1" = 700 ] && [ "$m2" = 600 ] && ok "store 0700/0600" || bad "modes $m1/$m2"

echo "--- $pass passed, $fail failed"
[ $fail = 0 ]
