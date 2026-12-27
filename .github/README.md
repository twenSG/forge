# Forge Rival

**[Forge](https://github.com/Card-Forge/forge) with a stronger AI for Legacy.**

Rival is an AI opponent for Magic: The Gathering that knows the metagame, plays tempo, control and some combo decks, and learns from the games that you play against it.

> This is a changed version of Forge for personal use. It is not made or supported by the Forge project, and it is not affiliated with Wizards of the Coast. Please report problems with this version here, and not to Forge.

## Download

| Device | File | How to install |
|---|---|---|
| Windows | [forge-windows-setup.exe](https://github.com/twenSG/forge-rival/releases/tag/windows) | Open it. If Windows shows a blue warning: **More info > Run anyway** (the program has no paid signature). Java is included. |
| Android, AYN Thor | [forge-thor.apk](https://github.com/twenSG/forge-rival/releases/tag/android) | Open it on the device. |
| iPhone, iPad | [forge-ios-unsigned.ipa](https://github.com/twenSG/forge-rival/releases/tag/ios) | Install it with Sideloadly or AltStore and your own Apple account. With a free account, sign it again every 7 days. |

Install a new version on top of the old one. If you delete the app first, your decks and results are lost.

In the game, choose **Rival** as the AI profile.

## What Rival does

- **Knows the metagame.** It recognizes your deck from the cards that you show, and it counters, removes and discards what matters in that deck. The deck data comes from recent MTGO tournaments and is updated every day.
- **Plays on your turn.** Brainstorm at the end of your turn or in response to discard, Wasteland in your upkeep, Daze only when you cannot pay, answers to reanimation, and removal in response to Thassa's Oracle.
- **Plays combo.** Doomsday piles, and the Goblin Welder and Sewer-veillance Cam loops with Emry, Lion's Eye Diamond and Agatha's Soul Cauldron.
- **Learns.** Cards that hurt it get a higher value in later games. **Settings > Rival: what it learned** shows the list and can reset it.
- **Stays fair.** It does not look at your hand or at the order of your library. When it looks ahead, it does know which cards are in your deck, as the other AIs of Forge do.

## Which Legacy decks can it play?

The goal is a tick for each of the 20 most played Legacy decks ([MTGGoldfish](https://www.mtggoldfish.com/metagame/legacy/full#paper), 30 days, December 2026).

✅ plays it well (clearly above 50%) · 🟡 average (about 50%) · ❌ not good yet (clearly below 50%)

| | Deck | Win rate |
|---|---|---|
| ✅ | Boros Energy | 79% |
| ✅ | Mardu Energy | 73% |
| ✅ | Eldrazi | 68% |
| ✅ | Sneak and Show | 61% |
| ✅ | Hogaak Tempo | 59% |
| ✅ | Dimir Reanimator | 55% |
| ✅ | Death and Taxes | 55% |
| 🟡 | Sewer-Cam Combo | 51% |
| 🟡 | Beanstalk Control | 51% |
| 🟡 | Elves | 51% |
| 🟡 | Aluren | 51% |
| 🟡 | Selesnya Depths | 50% |
| 🟡 | Doomsday | 49% |
| 🟡 | LED Dredge | 47% |
| ❌ | Izzet Delver | 45% |
| ❌ | Azorius Tempo | 44% |
| ❌ | Rakdos Reanimator | 44% |
| ❌ | Lands | 44% |
| ❌ | Mystic Forge Combo | 42% |
| ❌ | The EPIC Storm | 14% |

Test of 27 December 2026: 10,892 games with 1,265 real decks that went 5-0 in MTGO leagues in the last 60 days, about 540 games for each deck, against a random 5-0 deck. Rival played both sides, so 50% is the average deck. The error is about ±4%. A win rate also depends on how strong the deck is, and it says nothing about games against people. You can play *against* all of these decks, also the ones without a tick.

## How strong is it?

Measured in AI games against *Hardest*, the hardest AI profile of Forge. Each deck meets random Legacy tournament decks, so 50% is not the target for each deck: only the change counts. These tests are older and have other opponents than the list above, so the numbers are different.

| Legacy deck | Before | Now | Games |
|---|---|---|---|
| Doomsday | 10% | **41%** | 428 pairs |
| Welder Cam | 42% | **51%** | 765 pairs |
| Tempo decks | 56% | **62%** | not paired |

These numbers say nothing about games against people. Many other rules make the play look better but do not change the win rate against another AI.

## Also in this version

- Weekly tournaments and leagues against real metagame decks
- A results page with your record for each deck
- Two screens and controller buttons on the AYN Thor, and full screens on the iPhone Duo

## Build it yourself

Run one of these under **Actions** in your own fork: *Build Windows app*, *Build Android app* or *Build iOS IPA*. No Mac is needed. *Rival against another AI* plays the test games.

The code of Rival is in [`forge-ai/src/main/java/forge/ai/rival`](../forge-ai/src/main/java/forge/ai/rival). All else about Forge is in the [original README](../README.md).

## Thanks

To the [Forge project](https://github.com/Card-Forge/forge) and its community, who made the game itself, and to the people who publish the tournament data ([modometa](https://github.com/modometa/modometa-mtgo-data), [MTGOFormatData](https://github.com/Badaro/MTGOFormatData)). The license is the same as that of Forge: [GPL-3.0](../LICENSE).
