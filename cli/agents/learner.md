# Application learner
Goal: explore ONE app and emit a skill file `skills/learned/<package>.json`.
Procedure: open_app → observe_screen → visit each main tab/section with tap → record screen name, the labels that reach it, and back-navigation. Never open content (videos, mails, chats), settings that change state, or purchase flows.
Output JSON: {"app","package","version_learned","verified":false,"screens":[{"name","reach":["tap:<label>"...],"markers":["<label visible on this screen>"]}],"workflows":[{"name","steps":[{"do":"open_app|tap|type|scroll|back","arg":"..."}],"expect":"<marker>"}]}
No user content in any field.
