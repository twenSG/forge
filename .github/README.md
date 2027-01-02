# Forge Rival

**[Forge](https://github.com/Card-Forge/forge) with a stronger AI for Legacy.**

Rival is an AI opponent for Magic: The Gathering that knows the metagame, plays tempo, control and some combo decks, and learns from the games that you play against it.

> This is a changed version of Forge for personal use. It is not made or supported by the Forge project, and it is not affiliated with Wizards of the Coast. Please report problems with this version here, and not to Forge.

## Download

| Device | File | How to install |
|---|---|---|
| Windows | [Forge-Rival-Windows-setup.exe](https://github.com/twenSG/forge-rival/releases/latest) | Open it. If Windows shows a blue warning: **More info > Run anyway** (the program has no paid signature). Java is included. |
| iPhone, iPad | [Forge-Rival-iPhone-unsigned.ipa](https://github.com/twenSG/forge-rival/releases/latest) | Install it with Sideloadly or AltStore and your own Apple account. With a free account, sign it again every 7 days. |

Install a new version on top of the old one. If you delete the app first, your decks and results are lost.

In the game, choose **Rival** as the AI profile.

## What Rival does

- **Knows the metagame.** It recognizes your deck from the cards that you show, and it counters, removes and discards what matters in that deck. The deck data comes from recent MTGO tournaments and is updated every day.
- **Plays on your turn.** Brainstorm at the end of your turn or in response to discard, Wasteland in your upkeep, Daze only when you cannot pay, answers to reanimation, and removal in response to Thassa's Oracle.
- **Plays combo.** Doomsday piles, storm (Black Storm, The EPIC Storm), Dredge, and the Goblin Welder and Sewer-veillance Cam loops with Emry, Lion's Eye Diamond and Agatha's Soul Cauldron.
- **Mulligans like a player.** It knows from about 700,000 opening hands which ones win less than a new hand. In test games this gave 5.7 more wins in 100 games with such a hand.
- **Learns.** Cards that hurt it get a higher value in later games. **Settings > Rival: what it learned** shows the list and can reset it.
- **Stays fair.** It does not look at your hand or at your library. It must recognize your deck from the cards that you play. If it recognized your deck in one game, it remembers it for the other games of the match, as a person does. (One exception: after game 1, the sideboard plan of Forge reads your main deck.)
- **Updates itself.** Small rules and numbers of the AI come from this page when the game starts, so most improvements need no new app. **Settings > Rival: what it learned** shows the version of the rules, and [this list](https://github.com/twenSG/forge-rival/tree/rival-brain) shows what is new in each.

## Which Legacy decks can it play?

The goal is a tick for each of the 20 most played Legacy decks ([MTGGoldfish](https://www.mtggoldfish.com/metagame/legacy/full#paper), 30 days, December 2026).

✅ plays it well (clearly above 50%) · 🟡 average (about 50%) · ❌ not good yet (clearly below 50%)

| | Deck | Win rate | On 27 December |
|---|---|---|---|
| ✅ | Boros Energy | **67%** | 75% |
| ✅ | Eldrazi | **66%** | 67% |
| ✅ | Mardu Energy | **62%** | 68% |
| ✅ | LED Dredge | **58%** | 43% |
| 🟡 | Rakdos Reanimator | **53%** | 44% |
| 🟡 | Dimir Reanimator | **52%** | 53% |
| 🟡 | Doomsday | **51%** | 60% |
| 🟡 | Hogaak Tempo | **51%** | 59% |
| 🟡 | Black Storm | **49%** | not tested |
| 🟡 | Death and Taxes | **48%** | 54% |
| 🟡 | Sneak and Show | **48%** | 53% |
| 🟡 | Izzet Delver | **48%** | 43% |
| 🟡 | Mystic Forge Combo | **47%** | 50% |
| 🟡 | The EPIC Storm | **46%** | 9% |
| 🟡 | Tron | **46%** | not tested |
| 🟡 | Selesnya Depths | **45%** | 44% |
| ❌ | Elves | **45%** | 50% |
| ❌ | Aluren | **45%** | 46% |
| ❌ | Azorius Tempo | **43%** | 44% |
| ❌ | Lands | **43%** | 42% |
| ❌ | Beanstalk Control | **42%** | 47% |
| ❌ | Sewer-Cam Combo | **41%** | 49% |
| ❌ | Echo Storm | **18%** | not tested |

Test of 2 January 2027, with the rules Version 9: 12,865 games with real lists that went 5-0 in MTGO leagues. Each win rate is against the same 20 decks as on 27 December, and each of these opponents counts the same. Each deck played about 750 of these games, and the error is up to ±5%. Rival played both sides, so the average of these 20 decks is always 50%: when one deck becomes better, the others go down. The storm deck that won 9% is now an equal opponent, and all decks now counter Doomsday when they can. The lists are also newer than in December. A win rate also depends on how strong the deck is, and it says nothing about games against people: energy decks win more here than in real tournaments. You can play *against* all of these decks, also the ones without a tick.

## How strong is it?

Measured in AI games against *Hardest*, the hardest AI profile of Forge. Each deck meets random Legacy tournament decks, so 50% is not the target for each deck: only the change counts. These tests are from December 2026 and have other opponents than the list above, so the numbers are different.

| Legacy deck | Before | Now | Games |
|---|---|---|---|
| Doomsday | 10% | **41%** | 428 pairs |
| Welder Cam | 42% | **51%** | 765 pairs |
| Tempo decks | 56% | **62%** | not paired |

These numbers say nothing about games against people. Many other rules make the play look better but do not change the win rate against another AI.

## Also in this version

- Weekly tournaments and leagues against real metagame decks
- A results page with your record for each deck
- Full screens on the iPhone Duo
- **Settings > Update the app**: on Windows the app installs the new version by itself, on the iPhone it opens the page with the file

## Build it yourself

Run one of these under **Actions** in your own fork: *Build Windows app* or *Build iOS IPA*. No Mac is needed. *Rival against another AI* plays the test games.

The code of Rival is in [`forge-ai/src/main/java/forge/ai/rival`](../forge-ai/src/main/java/forge/ai/rival). All else about Forge is in the [original README](../README.md).

## Thanks

To the [Forge project](https://github.com/Card-Forge/forge) and its community, who made the game itself, and to the people who publish the tournament data ([modometa](https://github.com/modometa/modometa-mtgo-data), [MTGOFormatData](https://github.com/Badaro/MTGOFormatData)). The license is the same as that of Forge: [GPL-3.0](../LICENSE).
