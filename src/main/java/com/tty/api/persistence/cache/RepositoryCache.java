package com.tty.api.persistence.cache;

import com.tty.api.Log;
import com.tty.api.persistence.model.EntityModel;
import com.tty.api.persistence.query.Query;
import com.tty.api.persistence.result.ChangeSet;
import com.tty.api.dto.PageResult;

import com.github.benmanes.caffeine.cache.*;
import org.jspecify.annotations.NonNull;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;


public final class RepositoryCache<T> {

    public enum Kind {
        ONE,
        ALL,
        PAGE,
        COUNT
    }

    public record Key<T>(Query<T> query, Kind kind, int page, int size) {}

    private static final class Entry<T> {
        final Key<T> key;
        final CompletableFuture<Object> future = new CompletableFuture<>();
        boolean loading = true;
        Object value;

        Entry(Key<T> key) {
            this.key = key;
        }
    }

    private final Log log;
    private final Object lock = new Object();
    private final EntityModel<T, ?> model;
    private final String entityName;
    private final BiFunction<Query<T>, T, Long> rankFn;
    private final Cache<Key<T>, Entry<T>> singles, collections;
    private final Map<Key<T>, Entry<T>> entries = new HashMap<>();
    private final Map<Object, Set<Key<T>>> byOwner = new HashMap<>();
    private final Map<Object, Set<Key<T>>> byEntity = new HashMap<>();
    private final Set<Key<T>> unscoped = new HashSet<>();
    private final Queue<Entry<T>> removed = new ConcurrentLinkedQueue<>();

    private record Slot<E>(CompletableFuture<Object> hit, Entry<E> entry) {}

    public RepositoryCache(Log log, EntityModel<T, ?> model, CachePolicy policy, Ticker ticker, BiFunction<Query<T>, T, Long> rankFn) {
        this.log = log;
        this.model = Objects.requireNonNull(model);
        this.entityName = model.entityType().getSimpleName();
        this.rankFn = Objects.requireNonNull(rankFn);
        this.singles = this.build(policy.singleEntries(), policy, ticker);
        this.collections = this.build(policy.collectionEntries(), policy, ticker);
    }

    private Cache<Key<T>, Entry<T>> build(long capacity, CachePolicy policy, Ticker ticker) {
        return Caffeine.newBuilder()
                .maximumSize(capacity)
                .ticker(ticker)
                .executor(Runnable::run)
                .expireAfter(new Expiry<Key<T>, Entry<T>>() {
                    public long expireAfterCreate(@NonNull Key<T> key, Entry<T> entry, long now) {
                        return negative(entry.value) ? policy.missTtl().toNanos() : policy.ttl().toNanos();
                    }

                    public long expireAfterUpdate(@NonNull Key<T> key, @NonNull Entry<T> entry, long now, long duration) {
                        return this.expireAfterCreate(key, entry, now);
                    }

                    public long expireAfterRead(@NonNull Key<T> key, @NonNull Entry<T> entry, long now, long duration) {
                        return duration;
                    }
                }).removalListener((key, entry, cause) -> {
                    if (entry != null) this.removed.add(entry);
                }).build();
    }

    private boolean negative(Object value) {
        return value instanceof Optional<?> o && o.isEmpty()
                || value instanceof List<?> l && l.isEmpty()
                || value instanceof PageResult<?> p && p.records().isEmpty()
                || value instanceof Long n && n == 0L;
    }

    private Cache<Key<T>, Entry<T>> cache(Key<T> key) {
        return key.kind() == Kind.ONE ? this.singles : this.collections;
    }

    private Set<Object> domain(Key<T> key) {
        return this.model.grouped() ? key.query().ownerValues(this.model.ownerProperty()) : null;
    }

    private void register(Entry<T> entry) {
        this.entries.put(entry.key, entry);
        Set<Object> owners = domain(entry.key);
        if (owners == null) this.unscoped.add(entry.key);
        else
            for (Object owner : owners)
                this.byOwner.computeIfAbsent(owner, k -> new HashSet<>()).add(entry.key);
    }

    private void unregister(Entry<T> entry) {
        if (!this.entries.remove(entry.key, entry)) return;
        this.unscoped.remove(entry.key);
        Set<Object> owners = domain(entry.key);
        if (owners != null)
            for (Object owner : owners) {
                var keys = this.byOwner.get(owner);
                if (keys != null) {
                    keys.remove(entry.key);
                    if (keys.isEmpty()) this.byOwner.remove(owner);
                }
            }
        this.unindexPage(entry);
    }

    @SuppressWarnings("unchecked")
    private void indexPage(Entry<T> entry) {
        if (entry.key.kind() != Kind.PAGE || !(entry.value instanceof PageResult)) return;
        for (T record : ((PageResult<T>) entry.value).records())
            this.byEntity.computeIfAbsent(this.model.id(record), k -> new HashSet<>()).add(entry.key);
    }

    @SuppressWarnings("unchecked")
    private void unindexPage(Entry<T> entry) {
        if (entry.key.kind() != Kind.PAGE || !(entry.value instanceof PageResult)) return;
        for (T record : ((PageResult<T>) entry.value).records()) {
            Object id = this.model.id(record);
            var keys = this.byEntity.get(id);
            if (keys != null) {
                keys.remove(entry.key);
                if (keys.isEmpty()) this.byEntity.remove(id);
            }
        }
    }

    private void drain() {
        for (Entry<T> entry; (entry = this.removed.poll()) != null; )
            if (!entry.loading) this.unregister(entry);
    }

    private Slot<T> acquire(Key<T> key) {
        synchronized (this.lock) {
            this.drain();
            var cached = this.cache(key).getIfPresent(key);
            this.drain();
            if (cached != null) {
                return new Slot<>(cached.future, null);
            }
            var existing = this.entries.get(key);
            if (existing != null && existing.loading) {
                return new Slot<>(existing.future, null);
            }
            if (existing != null) this.unregister(existing);
            var entry = new Entry<>(key);
            this.register(entry);
            return new Slot<>(null, entry);
        }
    }

    public CompletableFuture<Object> load(Key<T> key, Supplier<CompletableFuture<Object>> loader) {
        var slot = this.acquire(key);
        this.logLookup(this.entityName, key.kind().name(), key.query(), key.page(), key.size(), slot.hit() != null);

        if (slot.hit() != null) {
            return slot.hit();
        }
        Entry<T> entry = slot.entry();
        CompletableFuture<Object> loading;
        try {
            loading = Objects.requireNonNull(loader.get(), "loader future");
        } catch (Throwable ex) {
            loading = CompletableFuture.failedFuture(ex);
        }
        loading.whenComplete((value, error) -> {
            Throwable failure = error;
            synchronized (lock) {
                entry.loading = false;
                if (this.entries.get(key) == entry) {
                    if (failure == null) {
                        try {
                            entry.value = Objects.requireNonNull(value, "cache result");
                            this.cache(key).put(key, entry);
                            this.indexPage(entry);
                            this.drain();
                        } catch (Throwable ex) {
                            failure = ex;
                            this.unregister(entry);
                            this.cache(key).invalidate(key);
                        }
                    } else this.unregister(entry);
                }
            }
            if (failure == null) entry.future.complete(value);
            else entry.future.completeExceptionally(failure);
        });
        return entry.future;
    }

    public Object peek(Key<T> key) {
        Object value;
        synchronized (lock) {
            this.drain();
            var entry = this.cache(key).getIfPresent(key);
            this.drain();
            value = entry == null ? null : entry.value;
        }
        this.logLookup(this.entityName, key.kind().name(), key.query(), key.page(), key.size(), value != null);

        return value;
    }

    public void invalidate(ChangeSet<T> changes) {
        if (changes.changes().isEmpty()) return;
        int invalidated;
        synchronized (lock) {
            this.drain();
            Set<Key<T>> toInvalidate = new HashSet<>();

            for (var change : changes.changes()) {
                T before = change.before();
                T after = change.after();
                T indexEntity = before != null ? before : after;
                var pageKeys = this.byEntity.get(this.model.id(indexEntity));
                if (pageKeys == null || pageKeys.isEmpty()) {
                    this.addMatchingRanges(before, after, toInvalidate);
                    continue;
                }
                for (Key<T> pageKey : pageKeys) {
                    Query<T> query = pageKey.query();
                    int nb = pageKey.page();
                    int lo = nb;
                    int hi = Integer.MAX_VALUE;
                    if (after != null) {
                        int na = this.pageOf(after, query, pageKey.size());
                        lo = Math.min(nb, na);
                        hi = Math.max(nb, na);
                    }
                    this.invalidatePageRange(query, lo, hi, toInvalidate);
                }
            }

            Set<Key<T>> candidates = new HashSet<>(unscoped);
            if (model.grouped())
                for (var change : changes.changes()) {
                    if (change.before() != null)
                        candidates.addAll(byOwner.getOrDefault(model.owner(change.before()), Set.of()));
                    if (change.after() != null)
                        candidates.addAll(byOwner.getOrDefault(model.owner(change.after()), Set.of()));
                }
            for (Key<T> key : candidates) {
                if (key.kind() == Kind.PAGE) continue;
                var entry = this.entries.get(key);
                if (entry == null) continue;
                boolean affected = changes.changes().stream().anyMatch(c -> key.query().matches(c.before()) || key.query().matches(c.after()));
                if (affected) toInvalidate.add(key);
            }

            invalidated = 0;
            for (Key<T> key : toInvalidate) {
                var entry = this.entries.get(key);
                if (entry == null) continue;
                this.unregister(entry);
                this.cache(key).invalidate(key);
                invalidated++;
            }
            this.drain();

        }
        this.logInvalidate(this.entityName, invalidated, changes.changes().size());
    }

    private void addMatchingRanges(T before, T after, Set<Key<T>> sink) {
        T anchor = after != null ? after : before;
        Set<Query<T>> seen = new HashSet<>();
        for (Entry<T> e : this.entries.values()) {
            Key<T> k = e.key;
            if (k.kind() != Kind.PAGE || !k.query().matches(anchor)) continue;
            Query<T> q = k.query();
            if (!seen.add(q)) continue;
            int size = k.size();
            int lo, hi = Integer.MAX_VALUE;
            if (before != null && after != null) {
                int p1 = this.pageOf(before, q, size);
                int p2 = this.pageOf(after, q, size);
                lo = Math.min(p1, p2);
                hi = Math.max(p1, p2);
            } else {
                lo = this.pageOf(anchor, q, size);
            }
            this.invalidatePageRange(q, lo, hi, sink);
        }
    }

    private void invalidatePageRange(Query<T> query, int lo, int hi, Set<Key<T>> sink) {
        for (Entry<T> e : this.entries.values()) {
            Key<T> k = e.key;
            if (k.kind() == Kind.PAGE && k.page() >= lo && k.page() <= hi && k.query().equals(query))
                sink.add(k);
        }
    }

    private int pageOf(T entity, Query<T> query, int size) {
        long rank = this.rankFn.apply(query, entity);
        return (int) (rank / size) + 1;
    }

    public void clear() {
        synchronized (lock) {
            entries.clear();
            byOwner.clear();
            byEntity.clear();
            unscoped.clear();
            singles.invalidateAll();
            collections.invalidateAll();
            this.drain();
        }
    }

    public int queryCount() {
        synchronized (lock) {
            singles.cleanUp();
            collections.cleanUp();
            this.drain();
            return entries.size();
        }
    }

    public int singleCount() {
        synchronized (lock) {
            singles.cleanUp();
            this.drain();
            return (int) singles.estimatedSize();
        }
    }

    public int collectionCount() {
        synchronized (lock) {
            collections.cleanUp();
            this.drain();
            return (int) collections.estimatedSize();
        }
    }

    private void logLookup(String entity, String kind, Query<?> query, int page, int size, boolean hit) {
        if ("PAGE".equals(kind)) {
            this.log.debug("[cache] {} {} {} {} page={} size={}", entity, kind, hit ? "HIT" : "MISS", query, page, size);
        } else {
            this.log.debug("[cache] {} {} {} {}", entity, kind, hit ? "HIT" : "MISS", query);
        }
    }

    public void logInvalidate(String entity, int invalidated, int changes) {
        this.log.debug("[cache] {} invalidate {}/{}", entity, invalidated, changes);
    }

}
