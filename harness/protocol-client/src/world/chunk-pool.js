const crypto = require('node:crypto');

// Content-hashed Copy-on-Write pool for decoded prismarine-chunk columns.
// Immutable base columns are shared across teammates in the same worker;
// per-bot block_change/multi_block_change overlays live strictly on each
// ClientMovement instance so per-player virtual blocks never leak across bots.
class WorkerChunkPool {
  constructor(version = '26.3', maxEntries = 2048) {
    this.Chunk = require('@wp2508/prismarine-chunk')(version);
    this.maxEntries = maxEntries;
    this.entries = new Map();
    this.unreferenced = new Set(); // Insertion-ordered LRU of evictable (refs === 0) keys
    this.hits = 0;
    this.misses = 0;
  }

  hashKey(bytes, bounds) {
    const digest = typeof crypto.hash === 'function'
      ? crypto.hash('sha1', bytes, 'base64url')
      : crypto.createHash('sha1').update(bytes).digest('base64url');
    return `${bounds.minY}:${bounds.worldHeight}:${digest}`;
  }

  acquire(bytes, bounds) {
    if (!bytes || !bounds) return null;
    const key = this.hashKey(bytes, bounds);
    let entry = this.entries.get(key);
    if (entry) {
      entry.refs += 1;
      entry.lastUsed = Date.now();
      this.hits += 1;
      this.unreferenced.delete(key);
      return entry;
    }
    this.misses += 1;
    this.evictIfNeeded(this.maxEntries - 1);
    const chunk = new this.Chunk(bounds);
    chunk.load(bytes);
    entry = { key, chunk, refs: 1, lastUsed: Date.now() };
    this.entries.set(key, entry);
    return entry;
  }

  release(key) {
    const entry = this.entries.get(key);
    if (!entry) return;
    entry.refs = Math.max(0, entry.refs - 1);
    entry.lastUsed = Date.now();
    if (entry.refs === 0) {
      this.unreferenced.delete(key);
      this.unreferenced.add(key);
      this.evictIfNeeded(this.maxEntries);
    }
  }

  evictIfNeeded(limit = this.maxEntries) {
    while (this.entries.size > limit && this.unreferenced.size > 0) {
      const oldestKey = this.unreferenced.values().next().value;
      this.unreferenced.delete(oldestKey);
      const entry = this.entries.get(oldestKey);
      if (entry && entry.refs <= 0) {
        this.entries.delete(oldestKey);
      }
    }
  }

  purgeUnreferenced(maxKeep = 0) {
    const keep = Math.max(0, Number.isFinite(maxKeep) ? Math.floor(maxKeep) : 0);
    let evicted = 0;
    while (this.unreferenced.size > keep) {
      const oldestKey = this.unreferenced.values().next().value;
      this.unreferenced.delete(oldestKey);
      const entry = this.entries.get(oldestKey);
      if (entry && entry.refs <= 0) {
        this.entries.delete(oldestKey);
        evicted += 1;
      }
    }
    return evicted;
  }

  stats() {
    return { size: this.entries.size, hits: this.hits, misses: this.misses };
  }
}

module.exports = { WorkerChunkPool };
