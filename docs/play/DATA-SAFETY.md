# Google Play Data safety answers for the Play flavor

Status: draft for the Play release build described in `docs/PLAY-FLAVOR.md`.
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
The base manifest permits networking, and its network config permits loopback cleartext:
[AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6),
[network_security_config.xml L1-L10](../../android/app/src/main/res/xml/network_security_config.xml#L1-L10).
If the link fails Google's exclusion, the off-phone questions and answers must be declared by applicable data type, even when the computer belongs to the user.

## Answer reports emailed to the developer

[#336](https://github.com/louiscalata/opos-gpu-link/pull/336) prepares an email containing saved answer reports for the developer, through Android's app chooser. GPU Link adds no report server or account system; the selected email app handles sending, and the user sends it. Sending is disabled while `ReportEmail.DEVELOPER_EMAIL` is blank.
This draft treats emailed reports as optional developer collection, not sharing. The developer receives the report text and also the sender's email address, possibly a sender name, and email metadata, so those are declared or reviewed below.
Google's user-initiated exception covers transfers to third parties. It does not remove collection when the recipient is the developer.
A narrower reading is possible: the email app, not this app, sends the message. This draft does not rely on that reading.
The app does not enforce end-to-end encryption for report emails, and the developer can read the reports, so the encryption exclusion does not apply to reports.
Play's policy asks for reporting "without needing to exit the app". The external email handoff requires leaving GPU Link and does not meet this requirement. Resolve report delivery before release.

## Data collection and security

| Play Console question | Draft answer and code basis |
| --- | --- |
| Does the app collect or share any required user data types? | **Yes, for emailed answer reports** (see the section above). Questions, answers, history, and notes are stored on the phone. Questions and answers can travel to the paired computer under the owner decision above; saved answer reports (saved answer text, model names, reasons, optional notes, and dates and times) and the sender's email details reach the developer only by email. [HistoryStore.java L16-L25](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L16-L25), [ReportEmail.java on #336](https://github.com/louiscalata/opos-gpu-link/blob/93df8574/android/app/src/main/java/os/opos/launcher/ReportEmail.java). **Depends on: #336 and the in-app link PR.** |
| Is data collected? | **Yes, for emailed answer reports:** App activity → Other user-generated content and Personal info → Email address, both optional. Review sender name and email metadata before submission. The computer-link exclusion remains conditional. [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100), [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74). **Depends on: #336, in-app answer persistence, and TLS link PRs.** |
| Is data shared? | **No.** Reports go to the developer, a first party. The email app the user picks carries the message; that transfer happens at the user's own request. [MainActivity.java sendReports on #336](https://github.com/louiscalata/opos-gpu-link/blob/93df8574/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10333). **Depends on: #336.** |
| Are any data types required or optional? | **Optional.** Reports are sent only when the user taps **Email all saved reports to the developer**, confirms, and sends the email. The report note is optional. **Depends on: #336.** |
| What are the purposes, processing duration, and per-type handling? | **Proposed purpose: App functionality** (reviewing reported AI answers), to be confirmed against how reports are used, and applied to each collected type. Report emails are not processed ephemerally; confirm mailbox retention and deletion handling before submission. On the phone, history and reports persist until deletion, store eviction, or uninstall. [HistoryStore.java L118-L137](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L118-L137). **Depends on: #336 and owner choice.** |
| What privacy policy URL is required? | **Use `https://louiscalata.github.io/opos-gpu-link/privacy.html` in Play Console.** The #337 in-app action opens that URL in the phone's browser; the Play Console listing must be entered separately. [strings.xml L145-L148 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/res/values/strings.xml#L145-L148), [MainActivity.java L10200-L10207 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10200-L10207). **Depends on: #337 and listing entry.** |

The No answers mean no Play disclosure under the stated interpretation, not that the phone stores no text.
A user can put personal, financial, or health information into a question, note, or report.
[HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100),
[NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74),
[AnswerReports.java L22-L40 on #336](https://github.com/louiscalata/opos-gpu-link/blob/93df8574/android/app/src/main/java/os/opos/launcher/AnswerReports.java#L22-L40).

### Data types

The computer-link answers depend on the stated encryption exclusion. Emailed reports collect **Other user-generated content** and **Email address** (optional, not shared); review the report text, sender information, and email metadata against the remaining types before submitting any No.
The categories and type names follow Google's form. A content category can occur inside user-written text without being transmitted to the developer.

| Category and Play types | Answer | Code basis |
| --- | --- | --- |
| Location: approximate, precise | No / No | No location permission is declared in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11). Verify location in report text and network metadata before finalizing No; the computer link remains conditional. |
| Personal info: name, email, user IDs, address, phone number, race and ethnicity, political or religious beliefs, sexual orientation, other info | **Email address: Yes collected / No shared, optional.** Others: No / No | The developer receives the sender's address with each report email; verify sender name and other personal information in reports. Owner-written text is stored locally in [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100) or [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74); questions can also travel to the user's computer under the link interpretation. |
| Financial info: payment info, purchase history, credit score, other financial info | No / No | Financial information can appear in report text. Review emailed content before finalizing No; Android permissions do not establish its absence. |
| Health and fitness: health info, fitness info | No / No | No health or activity permission is declared. Review health and fitness information in emailed report text before finalizing No. |
| Messages: emails, SMS or MMS, other in-app messages | **Emails: review** / No | Review report emails as collected under this draft, including subject, sender, recipients, and body, and confirm the applicable message types before submission; absence of message permissions does not establish No. |
| Photos and videos: photos, videos | No / No | No camera or media-read permission is declared. Verify photo and video inputs and transfers, including system pickers and incoming intents, before finalizing No. |
| Audio files: voice or sound recordings, music files, other audio files | No / No | No microphone or audio-read permission is declared. Verify audio inputs and transfers, including system pickers and incoming intents, before finalizing No. |
| Files and docs: files and docs | No / No | Notes are stored locally. Verify document inputs and transfers beyond the declared text flows before finalizing No; absence of storage-read permission is insufficient. |
| Calendar: calendar events | No / No | No calendar permission is declared. Verify calendar information in app inputs and emailed reports before finalizing No. |
| Contacts: contacts | No / No | No contacts permission is declared. Verify selected contacts, app inputs, and contact information in emailed reports before finalizing No. |
| App activity: app interactions, in-app search history, installed apps, other user-generated content, other actions | **Other user-generated content: Yes collected / No shared, optional.** Other types: No / No | Answer reports (answer text, model name, reason, optional note, time) reach the developer only when the user emails them. Questions, answers, and notes are otherwise stored locally [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100), [NotebookStore.java L46-L74](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L46-L74). Review package-manager calls and manifest visibility declarations before ruling out installed-app data. |
| Web browsing: browsing history | No / No | The privacy action starts a browser intent; it does not read browsing history [MainActivity.java L10200-L10207 on #337](https://github.com/louiscalata/opos-gpu-link/blob/eaf7bf9404d6ad3bc62643b9d66082064c62ffae/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10200-L10207). **Depends on: #337.** |
| App info and performance: crash logs, diagnostics, other performance data | No / No | The shared Android log call records display geometry on the phone [HingeProbe.java L72-L83](../../android/app/src/main/java/os/opos/launcher/HingeProbe.java#L72-L83); [build.gradle L1-L21](../../android/app/build.gradle#L1-L21) declares no reporting SDK. |
| Device or other IDs: device or other IDs | No / No | No advertising-ID permission appears in [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11); the sideload service includes a derived paired-computer ID in local status [gpu_link.py L1063-L1069](../../phone-service/src/opos/gpu_link.py#L1063-L1069). **Depends on: Play pairing implementation and transfer review.** |

## Security practices

| Play Console item | Draft answer and code basis |
| --- | --- |
| Is all collected or shared data encrypted in transit? | **No.** Report emails travel through the user's email app and provider, and the app cannot attest that transport. The computer link is specified as TLS, conditional on implementation and verification. The base config denies general cleartext but permits `127.0.0.1`; it does not prove the Play listener uses TLS [network_security_config.xml L4-L10](../../android/app/src/main/res/xml/network_security_config.xml#L4-L10). The app cannot attest the transport chosen by a report share target [MainActivity.java L10347-L10356 on #336](https://github.com/louiscalata/opos-gpu-link/blob/93df8574/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10347-L10356). **Depends on: in-app TLS listener, companion pin, removal of Play loopback cleartext, and #336 transfer review.** The #335 manifest transform changes service and boot declarations, not this XML [play_manifest.py L77-L113 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L113). |
| Does the app provide a way to request data deletion? | **Not verified.** Before selecting Yes, publish a deletion-request address, explain how users request deletion, and confirm how the developer deletes report emails and retained copies. Local deletion does not delete developer-held email. Local erase controls are below; they are not a request to a developer. [HistoryStore.java L165-L177](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L165-L177), [NotebookStore.java L140-L155](../../android/app/src/main/java/os/opos/launcher/NotebookStore.java#L140-L155). |
| Independent security review badge | **Do not claim one from source code.** The manifest and network config describe controls, not an independent assessment [AndroidManifest.xml L12-L21](../../android/app/src/main/AndroidManifest.xml#L12-L21), [network_security_config.xml L1-L10](../../android/app/src/main/res/xml/network_security_config.xml#L1-L10). Owner evidence is required for this optional badge. |

The `INTERNET` permission is required for the local network path; it does not establish an Internet service or data collection.
[AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6).
The base manifest also declares a signature cable permission, foreground service permissions, notifications, boot reception, and wake lock [AndroidManifest.xml L2-L11](../../android/app/src/main/AndroidManifest.xml#L2-L11).
#335 substitutes `FOREGROUND_SERVICE_CONNECTED_DEVICE`, adds `CHANGE_WIFI_MULTICAST_STATE`, and removes boot reception [play_manifest.py L77-L103 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L103).
**Depends on: #335 packaged-permission check.**
The intended Play app has no Internet service path; its computer link stays on the user's network.
**Depends on: in-app link and companion network mode PRs.**
The Play artifact is intended to be a non-debuggable release build; #335 does not request a debuggable manifest in its bundle link command [build-play-bundle.sh L47-L53 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/android/scripts/build-play-bundle.sh#L47-L53).
**Depends on: #335 packaged-manifest check.**
The proposed Play build excludes phone-lane and Rewrite network calls, analytics, ads, accounts, crash reporting, and any developer server. #336 uses an external email app for report delivery, which requires leaving GPU Link and does not meet Play's in-app reporting requirement; resolve delivery and update this declaration before release.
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
- **Delete all reports:** removes the local report file and shows answers hidden by those reports. It does not delete email drafts, sent messages, or developer-held copies.
- **Uninstall:** app-private History, notes, and reports are removed with the app; cloud backup is disabled and the listed transfer domains are excluded [AndroidManifest.xml L12-L14](../../android/app/src/main/AndroidManifest.xml#L12-L14), [data_extraction_rules.xml L5-L17](../../android/app/src/main/res/xml/data_extraction_rules.xml#L5-L17). **Depends on: #336 for the report file.** Uninstall does not erase copies already shared to other apps or the computer.

## Release checks that can change these answers

- #336 prepares an email containing every saved report: up to 4,000 characters of saved answer text, model name, reason, optional note, and report date and time. It adds no separate question or app-version field. The confirmation names the report fields and the developer address. Sending is disabled while `ReportEmail.DEVELOPER_EMAIL` is blank. Setting the address enables external email delivery; it does not meet the requirement to report without leaving the app. **Depends on: #336 and the developer address.**
- Adding a developer report endpoint, analytics, crash reporting, ads, accounts, a remote model, or any other developer or third-party transfer requires another collection and sharing review. The base manifest permits networking [AndroidManifest.xml L6](../../android/app/src/main/AndroidManifest.xml#L6), and the #336 chooser can transfer report text to another app [MainActivity.java L10347-L10356 on #336](https://github.com/louiscalata/opos-gpu-link/blob/93df8574/android/app/src/main/java/os/opos/launcher/MainActivity.java#L10347-L10356).
- If the owner cannot substantiate the end-to-end encryption exclusion, change **No collected** to **Yes** for applicable content types, at least other user-generated content, and answer each type's purpose, optionality, retention, security, and deletion questions. Questions and answers are explicit local fields [HistoryStore.java L64-L100](../../android/app/src/main/java/os/opos/launcher/HistoryStore.java#L64-L100); the planned link carries that content to the computer. **Depends on: Play link implementation and owner policy decision.**
- Inspect the exact signed Play bundle for manifest permissions, cleartext policy, compiled code, and report behavior. #335 transforms service and boot declarations [play_manifest.py L77-L113 on #335](https://github.com/louiscalata/opos-gpu-link/blob/2e8c38bc5ad108032f6abe69b59f7a5aaf7cab28/tools/play_manifest.py#L77-L113), while the base config allows loopback cleartext [network_security_config.xml L7-L9](../../android/app/src/main/res/xml/network_security_config.xml#L7-L9). **Depends on: Play flavor integration and packaged-artifact check.**
