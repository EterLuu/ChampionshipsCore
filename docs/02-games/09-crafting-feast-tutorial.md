# CraftingFeast tutorial

The first tournament round normally opens with 180 seconds of unscored practice in each team's restaurant. Use the recipe book for vanilla recipes. You can prepare later dishes early, but only the current guest appears. Finish each step to unlock the next.

| Step | Action | Completion |
| --- | --- | --- |
| 1 | Wait for `#1` to order. Right-click the seated guest with bread. | Deliver one bread. |
| 2 | Serve VIP `★#2`. VIPs pay more and wait less. | Deliver one glass. |
| 3 | Watch `#3` order uncraftable bedrock. | Wait 10 seconds from seating until the guest leaves. |
| 4 | Once delivery opens, put a baked potato in the delivery barrel. | Fill the shelf and wait for courier pickup. |

Guests order automatically. Right-click during ordering to accept early. Guests favor seats near the counter while respecting regular and VIP preferences. Patience starts at seating, so prepare food while guests walk. Regular practice guests wait 240 seconds. Stuck or missing guests get replacements without advancing the lesson.

## Prompts

The opening title, board and action bar wait for the first order at the counter. Only opening and completion use full-screen titles. The board on the kitchen side of the window follows orders, seating, service and delivery. It leaves recipes to players and never scans inventories or furnaces. Delivery, wrong-item and courier messages take priority for two seconds.

Hints during waits explain rules even if players run out of time.

| When | Rule |
| --- | --- |
| First order | Find ingredients at the resource wall and supply barrels. Use the recipe book and accept orders early. |
| VIP | Furnaces refuel automatically in lessons and matches. Vanilla ignition and processing preserve smoker speed for food and blast furnace speed for ore. Use a regular furnace for glass. |
| Before the bedrock guest sits | A `?` order accepts one finished item that matches the description. |
| After seating | Deliver all `×N` items together. Right-clicking this guest with an item prompts you to wait. A timeout awards nothing, resets the streak and lowers reputation. Existing points remain. |
| Delivery | In competition all teams race for one order. The bonus falls by rank. Seventh and later earn base points. Delivery timeout costs no points or streak. |
| Open practice | Every six seconds hints rotate through unscored practice, quantities, transfer chests, trash and the `✦` rare guest bonus. |

## Delivery and open practice

Three seconds after the bedrock guest leaves, each team gets its own 90-second potato order without cross-team rankings. On expiry, a new order number appears five seconds later. Prompts follow the current number and shelf contents. Successful pickup ends dispatches and the courier leaves normally.

After all goals, a random party from the full map menu arrives about every eight seconds, up to two tables at once. Guests choose random dining room seats. Without a delivery slot, open practice starts after step three.

## Configuration and lifecycle

Set `games.CraftingFeast.rules.tutorial-seconds` in `config/games.yml`. In [map overrides](03-map-editing.md#map-overrides), `tutorial-enabled` defaults to `true`. Set it to `false` for chat instructions. Sync restaurants and publish a new revision. Supply ingredients and stations for one each of bread, glass and baked potato. Practice uses the map menu's names, base points and appearance. See [crafting requirements](../04-development/06-game-integration.md#sky-islands-gathering-and-crafting).

Edit `games.CraftingFeast.tutorial` in `config/message.yml` for copy and `presentation.world-text.profiles.crafting-feast-tutorial` for board styling.

| Component | Responsibility |
| --- | --- |
| `GamePreparation` | Lesson timer, cancellation and match start callback |
| `FeastLesson` | Entry teleport and restaurant clock per team |
| `FeastTutorial` | Ordered progress without skips or duplicates |
| `FeastCoach` | Board and hints from actual guests and shelves |

Teleport online players into the ready kitchen before applying Adventure mode and tools so lobby rules cannot override the mode. Finish native respawn before resuming team progress on reconnect. Guests, couriers and orders belong to this lesson alone. Spectators cannot interact. On finish, skip, cancellation or reset, cancel pending prompts and spawns and remove temporary entities before scoring starts.

Test on Core with a real Paper restaurant. Let guests walk to test pathfinding. Cover timeouts, reopened orders, courier departures and callback cleanup after early exit. For shared state or protocol changes, include Worker in the [release checklist](../04-development/11-engineering-constraints-and-standards.md#release-checklist).
