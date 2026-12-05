# Google Play Data safety answers for the Play flavor

Status: draft for the Play release build described in the unmerged `docs/PLAY-FLAVOR.md` design.
The design is not a packaged Play build. Use these answers only after checking the exact signed bundle and its companion.
The sideload phone service and its loopback API are outside this declaration.

## Owner decision: the computer link

Google says: “Collect” means transmitting data from your app off a user’s device.
See [Google Play's Data safety definition](https://support.google.com/googleplay/android-developer/answer/10787469).
Google also excludes data sent off the phone when end-to-end encryption makes it unreadable to everyone except the sender and recipient.
This draft treats the owner’s computer as the recipient: questions and answers travel on the owner’s network, and neither the developer nor a third party receives them.
On that interpretation, the computer link is not declared as collected or shared.
This is an interpretation for the owner to approve. The fact that the developer receives nothing does not, by itself, satisfy Google's off-phone definition; the end-to-end encryption exclusion must apply.
The listener, companion pin, key custody, and absence of a developer endpoint need code and bundle verification.
**Depends on: in-app TLS link, pinned companion, and computer-only Play flavor PRs.**
The base manifest permits networking, while its network config still permits loopback cleartext:
[AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6),
[network_security_config.xml L1-L10](../../android/app/src/main/res/xml/network_security_config.xml#L1-L10).
If the link fails Google's exclusion, the off-phone questions and answers must be declared by applicable data type, even when the computer belongs to the user.

## Data collection and security

| Play Console question | Draft answer and code basis |
| --- | --- |
| Does the app collect or share any required user data types? | **No, conditional on the owner decision above.** History and notes use app-private preferences; the report branch creates a file under the app's private files directory. [MainActivity.java L613-L654](../../android/app/src/main/java/os/opos/launcher/MainActivity.java#L613-L654), [HistoryStore.java L16-L25](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L16-L25), [MainActivity.java L4293-L4301 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L4293-L4301). **Depends on: #336 report store and the in-app link PR.** |
| Is data collected? | **No disclosed types.** Questions and answers are held in local History, and notes are local records. The computer transfer uses the owner interpretation above. [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100), [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74). **Depends on: in-app answer persistence and TLS link PRs.** |
| Is data shared? | **No disclosed types.** The #336 share action invokes an Android chooser only after the owner taps Share reports; Google's specific user-initiated transfer exception is assumed. The chooser can pass report text to the app the owner selects. [MainActivity.java L10311-L10334 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10311-L10334). **Depends on: #336 report sharing and owner review of its disclosure.** |
| Are any data types required or optional? | **Not asked under No.** The app accepts owner-written questions and notes locally; the report note is optional. [HistoryStore.java L90-L96](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L90-L96), [NotebookStore.java L56-L63](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L56-L63), [MainActivity.java L4329-L4358 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L4329-L4358). **Depends on: #336.** |
| What are the purposes, processing duration, and per-type handling? | **Not asked under No.** Local history and report entries persist until cleared, evicted by their store limits, or removed with the app; neither is merely ephemeral. [HistoryStore.java L118-L137](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L118-L137), [AnswerReports.java L72-L85 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/AnswerReports.java#L72-L85). **Depends on: #336 and Play answer storage.** |
| What privacy policy URL is required? | **Use `https://louiscalata.github.io/opos-gpu-link/privacy.html` in Play Console.** The #337 in-app action opens that URL in the phone's browser; the Play Console listing must be entered separately. [strings.xml L145-L148 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/res/values/strings.xml#L145-L148), [MainActivity.java L10200-L10207 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10200-L10207). **Depends on: #337 and listing entry.** |

The No answers mean no Play disclosure under the stated interpretation, not that the phone stores no text.
An owner can put personal, financial, or health information into a question, note, or report.
[HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100),
[NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74),
[AnswerReports.java L22-L40 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/AnswerReports.java#L22-L40).

### Data types

Every row answers **No collected / No shared** under the owner interpretation; no per-type purpose or optionality answer is selected.
The categories and type names follow Google's form. A content category can occur inside owner-written text without being transmitted to the developer.

| Category and Play types | Answer | Code basis |
| --- | --- | --- |
| Location: approximate, precise | No / No | No location permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); the computer link remains conditional. |
| Personal info: name, email, user IDs, address, phone number, race and ethnicity, political or religious beliefs, sexual orientation, other info | No / No | Owner-written text is stored locally in [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100) or [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74); questions can also travel to the owner's computer under the link interpretation. |
| Financial info: payment info, purchase history, credit score, other financial info | No / No | No financial data permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); owner-written text uses [HistoryStore.java L90-L96](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L90-L96). |
| Health and fitness: health info, fitness info | No / No | No health or activity permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); owner-written text uses [NotebookStore.java L56-L63](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L56-L63). |
| Messages: emails, SMS or MMS, other in-app messages | No / No | The manifest declares no message permission [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); questions and answers are stored locally in [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100), with the computer transfer covered above. |
| Photos and videos: photos, videos | No / No | No camera or media-read permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). |
| Audio files: voice or sound recordings, music files, other audio files | No / No | No microphone or audio-read permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). |
| Files and docs: files and docs | No / No | No storage-read permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); notes use local [NotebookStore.java L17-L32](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L17-L32). |
| Calendar: calendar events | No / No | No calendar permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). |
| Contacts: contacts | No / No | No contacts permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). |
| App activity: app interactions, in-app search history, installed apps, other user-generated content, other actions | No / No | Questions, answers, and notes are locally stored [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100), [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74); no package-query permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). |
| Web browsing: browsing history | No / No | The privacy action starts a browser intent; it does not read browsing history [MainActivity.java L10200-L10207 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10200-L10207). **Depends on: #337.** |
| App info and performance: crash logs, diagnostics, other performance data | No / No | The shared Android log call records display geometry on the phone [HingeProbe.java L72-L83](../../android/app/src/main/java/os/opos/launcher/HingeProbe.java#L72-L83); [build.gradle L1-L21](../../android/app/build.gradle#L1-L21) declares no reporting SDK. |
| Device or other IDs: device or other IDs | No / No | No advertising-ID permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); the sideload service includes a derived paired-computer ID in local status [gpu_link.py L1063-L1069](../../phone-service/src/opos/gpu_link.py#L1063-L1069). **Depends on: Play pairing implementation and transfer review.** |

## Security practices

| Play Console item | Draft answer and code basis |
| --- | --- |
| Is all collected or shared data encrypted in transit? | **Not asked under No.** The computer link is specified as TLS, conditional on implementation and verification. The base config denies general cleartext but permits `127.0.0.1`; it does not prove the Play listener uses TLS [network_security_config.xml L4-L10](../../android/app/src/main/res/xml/network_security_config.xml#L4-L10). The app cannot attest the transport chosen by a report share target [MainActivity.java L10325-L10329 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10325-L10329). **Depends on: in-app TLS listener, companion pin, removal of Play loopback cleartext, and #336 transfer review.** The #335 manifest transform changes service and boot declarations, not this XML [play_manifest.py L77-L113 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L113). |
| Does the app provide a way to request data deletion? | **Not asked under No.** The developer holds no app data under this draft, so there is no developer deletion request to make. Local erase controls are below; they are not a request to a developer. [HistoryStore.java L165-L177](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L165-L177), [NotebookStore.java L140-L155](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L140-L155). |
| Independent security review badge | **Do not claim one from source code.** The manifest and network config describe controls, not an independent assessment [AndroidManifest.xml L12-L21](../../android/app/src/main/AndroidManifest.xml#L12-L21), [network_security_config.xml L1-L10](../../android/app/src/main/res/xml/network_security_config.xml#L1-L10). Owner evidence is required for this optional badge. |

The `INTERNET` permission is required for the local network path; it does not establish an Internet service or data collection.
[AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6).
The base manifest also declares a signature cable permission, foreground service permissions, notifications, boot reception, and wake lock [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11).
#335 substitutes `FOREGROUND_SERVICE_CONNECTED_DEVICE`, adds `CHANGE_WIFI_MULTICAST_STATE`, and removes boot reception [play_manifest.py L77-L103 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L103).
**Depends on: #335 packaged-permission check.**
The intended Play app has no Internet service path; its computer link stays on the owner's network.
**Depends on: in-app link and companion network mode PRs.**
The Play artifact is intended to be a non-debuggable release build; #335 does not request a debuggable manifest in its bundle link command [build-play-bundle.sh L47-L53 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/android/scripts/build-play-bundle.sh#L47-L53).
**Depends on: #335 packaged-manifest check.**
The Play build must exclude phone-lane and Rewrite network calls and have no analytics, ads, accounts, crash reporting, or developer endpoint.
No analytics SDK is declared in [build.gradle L1-L21](../../android/app/build.gradle#L1-L21).
The shared Android `Log.d` calls record screen geometry, not question or answer text [HingeProbe.java L72-L83](../../android/app/src/main/java/os/opos/launcher/HingeProbe.java#L72-L83).
**Depends on: computer-only Play compilation, logging audit, and inspection of the signed bundle and companion.**
Opening the privacy policy passes its URL to the phone's browser, which handles the web request.
[MainActivity.java L10200-L10207 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10200-L10207),
[strings.xml L145-L148 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/res/values/strings.xml#L145-L148).
**Depends on: #337 privacy link.**

## Data deletion

- **Account deletion:** not applicable to the Play design with no accounts. The base manifest has no account permission and the app build declares no account SDK [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11), [build.gradle L1-L21](../../android/app/build.gradle#L1-L21). **Depends on: Play implementation without accounts and bundle audit.**
- **Forget this computer:** revoke the pairing and stop its work. The sideload service clears its paired record and link state [gpu_link.py L645-L681](../../phone-service/src/opos/gpu_link.py#L645-L681). **Depends on: Play in-app pairing and Forget implementation.** Forget does not erase text already copied to the computer.
- **Delete notes:** delete one note, or a notebook and its notes, from local preferences [NotebookStore.java L140-L155](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L140-L155), [NotebookStore.java L189-L199](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L189-L199). The phone offers a notebook deletion confirmation [MainActivity.java L3497-L3507](../../android/app/src/main/java/os/opos/launcher/MainActivity.java#L3497-L3507).
- **Clear answer history:** the confirmed action removes indexed local History entries [MainActivity.java L9785-L9796](../../android/app/src/main/java/os/opos/launcher/MainActivity.java#L9785-L9796), [HistoryStore.java L165-L177](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L165-L177). **Depends on: Play answer-store deletion parity.**
- **Delete reports:** the #336 control deletes its local report file [MainActivity.java L10337-L10353 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10337-L10353), [AnswerReports.java L83-L85 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/AnswerReports.java#L83-L85). **Depends on: #336.**
- **Uninstall:** app-private History, notes, and reports are removed with the app; cloud backup is disabled and the listed transfer domains are excluded [AndroidManifest.xml L12-L14](../../android/app/src/main/AndroidManifest.xml#L12-L14), [data_extraction_rules.xml L5-L17](../../android/app/src/main/res/xml/data_extraction_rules.xml#L5-L17). **Depends on: #336 for the report file.** Uninstall does not erase copies already shared to other apps or the computer.

## Release checks that can change these answers

- The #336 store saves answer, model, reason, and optional note, but no question or app version [AnswerReports.java L22-L40 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/AnswerReports.java#L22-L40). Its chooser sends **all** saved reports without a preview or fixed developer destination [MainActivity.java L10311-L10329 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10311-L10329). **Depends on: #336 report content, preview, and delivery decision.**
- Adding a developer report endpoint, analytics, crash reporting, ads, accounts, a remote model, or any other developer or third-party transfer requires a new collection and sharing review. The base manifest permits networking [AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6), and the #336 chooser can transfer report text to another app [MainActivity.java L10325-L10329 on #336](https://github.com/louiscalata/opos-gpu-link/blob/62901385a32228c1ef5fe190991a028560462497/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10325-L10329).
- If the owner cannot substantiate the end-to-end encryption exclusion, change **No collected** to **Yes** for applicable content types, at least other user-generated content, and answer each type's purpose, optionality, retention, security, and deletion questions. Questions and answers are explicit local fields [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100); the planned link carries that content to the computer. **Depends on: Play link implementation and owner policy decision.**
- Inspect the exact signed Play bundle for manifest permissions, cleartext policy, compiled code, and report behavior. #335 transforms service and boot declarations [play_manifest.py L77-L113 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L113), while the base config still allows loopback cleartext [network_security_config.xml L7-L9](../../android/app/src/main/res/xml/network_security_config.xml#L7-L9). **Depends on: Play flavor integration and packaged-artifact check.**
