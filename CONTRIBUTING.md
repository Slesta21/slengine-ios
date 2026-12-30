# Make your own overlay look

You can design a look for the Slengine overlay and send it in. If it gets in, everybody finds it in the app under
**Overlay → Style → By players**, with your GitHub name below it.

There is one app for everybody. Please do not publish your own APK of it without Slesta's
written permission (see [LICENSE](LICENSE)).

## How it works

1. Fork this repository and make your look on a branch.
2. Open a pull request. The template asks for all that is needed.
3. GitHub checks it by itself: does the app build, do the tests pass, does it stay within the rules, and it makes
   pictures of your look in every state of a draft. You see the result in the pull request. Fix what is red and push again.
4. When everything is green, Slesta looks at the pictures and the code and decides. A yes puts it into the next version.

Nobody has to be asked first. A look can be declined even when every check is green, for example because it is too close to
one that is already there.

## Rules for a look

- **Everything important can be read at a glance** on a small phone: whose turn it is, the first pick and why, two more picks,
  bans in the ban phase, and the result after the draft.
- **It only draws.** It shows what the app already worked out. No own ratings, data sets, servers, trackers or permissions.
- **It is light.** The game runs beside it: no pictures decoded while drawing, no animation that never stops.
- **It works in every language** and with the settings of the overlay (names off, ratings off, size).
- **It does not touch the other looks**, the name, the logo, the updates or the signing of the app.
- **No Supercell logo**, no real player names, nothing that looks like an official product.
- It has to be your work. Code from somebody else only with their permission, and say so.

## Where to write it

All of it is in `android-app/app/src/main/`:

| What | Where |
|---|---|
| Name of the look and your GitHub name | `java/…/model/DraftModels.kt`, `enum class OverlayStyle`, at the end, with `by = "you"` |
| Size, place and drawing | `java/…/service/HudStyles.kt`: search for `PIP`, the places that name it show what a look needs |
| One line that describes it | `java/…/ui/OverlayPage.kt`, `purpose`, where Pip has "Points to the brawler" |
| Translations of new texts | `assets/sprachen.json` |

The tests take every look that has a `by` and run it through all states of a draft. With JDK 17 and the Android SDK:

```bash
cd android-app
SLES_SHOTS=/tmp/looks gradle testDebugUnitTest --tests '*HudStylesTest.playersLooks*'
```

The pictures are then in `/tmp/looks` (make the folder first).

## Other changes

Fixes are welcome, too: keep them small, one thing per pull request. A pull request that touches the network, the
permissions, the updates, the signing or the workflows is marked by the check and needs a closer look, so it takes longer.

---

# Eigenen Overlay-Stil machen (kurz)

Repository forken, Stil bauen, Pull Request öffnen. GitHub prüft von selbst, ob die App baut, die Tests grün sind und die
Regeln stimmen, und macht Bilder von deinem Stil. Ist alles grün, entscheidet Slesta. Danach steht der Stil für alle in der
App unter **Overlay → Stil → Von Spielern**, mit deinem GitHub-Namen. Eigene APKs der App bitte nur mit schriftlicher Erlaubnis von Slesta veröffentlichen.
