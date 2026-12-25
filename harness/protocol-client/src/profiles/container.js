// The inventory mirror covers slots. The carried stack arrives separately on
// incremental updates, and alongside the slots on a full container refresh.
const cursors = new WeakMap();

function cursorItem(ctx) {
  if ('cursorItem' in ctx) return ctx.cursorItem;
  const connection = ctx.client.client;
  if (!connection?.on) return ctx.window?.carriedItem;
  if (!cursors.has(connection)) {
    const update = item => cursors.set(connection, item?.itemCount ? item : null);
    cursors.set(connection, undefined);
    connection.on('set_cursor_item', packet => update(packet.contents));
    connection.on('window_items', packet => {
      if ('carriedItem' in packet) update(packet.carriedItem);
    });
    connection.on('respawn', () => update(null));
    connection.on('close_window', () => update(null));
  }
  return cursors.get(connection);
}

function matchesStack(stack, expected, count) {
  if (!count) return !stack?.itemCount;
  return stack?.itemCount === count && (expected.itemId != null && stack.itemId != null
    ? stack.itemId === expected.itemId : stack.name === expected.name);
}

module.exports = { cursorItem, matchesStack };
