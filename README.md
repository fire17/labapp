# Lab app

A phone dashboard for an AI lab. It shows whether you can keep working, and for how long, even when every agent is out of tokens.

- **Home:** runway across all accounts, the active account's weekly % and burn rate per hour, when each capped account resets.
- **Usage:** weekly % per account over time, burn rate history, this week vs last.
- **Sessions:** live agent sessions with model, context fill and cost.
- **System:** component tiers and archived skills.

The Android app pairs with your own Mac over **Genie Link**, a direct [iroh](https://iroh.computer) connection: no server and no cloud account. On the Mac, a small Python process reads local files only (no model, no API key) and sends a snapshot only when something visibly changed. The phone never polls.

## Layout
| path | what |
|---|---|
| `android/` | the app (Kotlin, Jetpack Compose) |
| `feeder/snapshot.py` | builds one JSON snapshot from local files |
| `feeder/labapp-link.py` | pair / ping / push / watch over Genie Link (ALPN `labapp/1`) |
| `feeder/fake_phone.py`, `feeder/selftest.sh` | end-to-end link test without a device |
| `feeder/tests/` | snapshot test on a synthetic fixture |
| `CONTRACT.md` | wire protocol and snapshot fields |
| `.github/workflows/` | `test.yml` (tests) and `build.yml` (APK), kept separate |

## Builds
Every push to `main` runs the tests and, separately, builds a signed APK that replaces the file on the rolling
[`latest`](../../releases/tag/latest) release. A failing test never blocks the APK; the build notes say so.
All builds share one signing key (repo secrets `LABAPP_KEYSTORE_B64`, `LABAPP_KEYSTORE_PASSWORD`), so each APK
installs over the previous one.

## Run the Mac side
```sh
pip install iroh==1.1.0
python3 feeder/snapshot.py --pretty                          # what the phone would see
python3 feeder/labapp-link.py pair "LAB-APP <node>:<CODE>" --genie agent:you
python3 feeder/labapp-link.py watch --genie agent:you
```
Paths default to `~/.apiplan` and `~/.cship/live`. Override them with `LABAPP_APIPLAN_DIR`, `LABAPP_CSHIP_DIR` and `LABAPP_SIDUR_DIR`.

## Security
One phone pairs with one Mac, using a 6-character code that becomes a token. The phone stores only the token's hash, and only a tap in the app can unpair it. The Mac keeps its pairing in `~/.labapp/<id>/` (0700/0600) and never prints the token. v1 is read-only: nothing on the phone can change anything on the Mac.

## License
MIT
