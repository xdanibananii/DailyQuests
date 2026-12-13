package pl.dailyquests;

import io.papermc.paper.event.block.DragonEggFormEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.boss.BossBar;
import org.bukkit.boss.DragonBattle;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Coordinates normal Paper dragon battles with durable progression and trophy delivery. */
final class DragonBossSystem implements Listener {
    private final DailyQuestsPlugin plugin;
    private final DragonFightStore fights;
    private final DragonEggSystem eggs;
    private final DragonDamageAttribution attribution;
    private final Clock clock;
    private final Map<UUID, DragonFightStore.Fight> active = new HashMap<>();
    private final Set<UUID> completed = new HashSet<>();
    private final Map<UUID, PendingDeath> deaths = new HashMap<>();
    private final Map<DamageKey, PendingDamage> unsavedDamage = new HashMap<>();
    private final List<PendingHit> hits = new ArrayList<>();
    private boolean confirmationScheduled;
    private DragonBossSettings settings = DragonBossSettings.DEFAULT;
    private BukkitTask pulse;

    private record PendingDeath(EntityDeathEvent event, UUID worldId, String worldName,
                                Instant time, DragonFightStore.EggLocation location, int tick,
                                DragonBossSettings settings, boolean tracked) { }
    private record DamageKey(UUID dragon, UUID player) { }
    private record PendingDamage(String name, double damage) { }
    private record PendingHit(EntityDamageEvent event, UUID dragon, DragonDamageAttribution.Attacker attacker,
                              double healthBefore) { }

    DragonBossSystem(DailyQuestsPlugin plugin, DragonFightStore fights, DragonEggSystem eggs,
                     DragonDamageAttribution attribution) {
        this(plugin, fights, eggs, attribution, Clock.systemUTC());
    }

    DragonBossSystem(DailyQuestsPlugin plugin, DragonFightStore fights, DragonEggSystem eggs,
                     DragonDamageAttribution attribution, Clock clock) {
        this.plugin = plugin; this.fights = fights; this.eggs = eggs; this.attribution = attribution; this.clock = clock;
        reloadSettings();
    }

    boolean reloadSettings() {
        try { settings = DragonBossSettings.load(plugin.getConfig()); return true; }
        catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Nie przeładowano ustawień smoka Endu; zachowano poprzednie: " + ex.getMessage());
            return false;
        }
    }

    void start() {
        for (World world : plugin.getServer().getWorlds()) loadWorld(world);
        pulse = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 20L);
    }

    private void loadWorld(World world) {
        if (world.getEnvironment() != World.Environment.THE_END) return;
        for (EnderDragon dragon : world.getEntitiesByClass(EnderDragon.class)) prepare(dragon, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof EnderDragon dragon)) return;
        // The battle's dragon UUID is set only after the spawn event returns.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!event.isCancelled() && dragon.isValid()) prepare(dragon, true);
        });
    }

    @EventHandler public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) if (entity instanceof EnderDragon dragon) prepare(dragon, false);
    }

    @EventHandler public void onWorldLoad(WorldLoadEvent event) { loadWorld(event.getWorld()); }

    private DragonFightStore.Fight prepare(EnderDragon dragon, boolean freshSpawn) {
        if (dragon.getWorld().getEnvironment() != World.Environment.THE_END || dragon.isDead()
                || dragon.getHealth() <= 0 || dragon.getPhase() == EnderDragon.Phase.DYING
                || completed.contains(dragon.getUniqueId())) return null;
        DragonFightStore.Fight cached = active.get(dragon.getUniqueId());
        if (cached != null) return cached;
        try {
            Optional<DragonFightStore.Fight> saved = fights.activeFight(dragon.getUniqueId());
            if (saved.isEmpty() && (!settings.enabled() || fights.findKillByDragonId(dragon.getUniqueId()).isPresent())) return null;
            AttributeInstance maximum = dragon.getAttribute(Attribute.MAX_HEALTH);
            if (maximum == null) throw new IllegalStateException("Smok nie ma atrybutu maksymalnego życia");
            double oldHealth = dragon.getHealth();
            double oldMaximum = maximum.getValue();
            DragonFightStore.Fight fight = saved.isPresent() ? saved.get()
                    : fights.begin(dragon.getWorld().getUID(), dragon.getWorld().getName(), dragon.getUniqueId(),
                            settings::healthForLevel, clock.instant());
            maximum.setBaseValue(fight.maxHealth());
            // Paper clamps the attribute to the server's allowed range, including custom modifiers.
            double effectiveMaximum = maximum.getValue();
            if (!Double.isFinite(effectiveMaximum) || effectiveMaximum < 1)
                throw new IllegalStateException("Nieprawidłowy limit życia smoka w serwerze");
            if (saved.isEmpty()) {
                double fraction = freshSpawn || oldMaximum <= 0 ? 1 : Math.min(1, oldHealth / oldMaximum);
                dragon.setHealth(Math.min(effectiveMaximum, fraction * effectiveMaximum));
            } else if (oldHealth > effectiveMaximum) dragon.setHealth(effectiveMaximum);
            String title = "Smok Endu [Poziom " + fight.level() + "]";
            dragon.customName(Component.text(title, NamedTextColor.LIGHT_PURPLE));
            dragon.setCustomNameVisible(true);
            BossBar bar = dragon.getBossBar();
            if (bar != null) bar.setTitle(title);
            active.put(dragon.getUniqueId(), fight);
            return fight;
        } catch (SQLException | RuntimeException ex) {
            plugin.getLogger().warning("Nie przygotowano smoka Endu " + dragon.getUniqueId() + ": " + ex.getMessage());
            return null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        // Paper emits the accepted damage event on the parent after part and invulnerability reductions.
        if (event.isCancelled() || !(event.getEntity() instanceof EnderDragon dragon)
                || deaths.containsKey(dragon.getUniqueId())) return;
        double damage = event.getFinalDamage();
        if (!Double.isFinite(damage) || damage <= 0 || prepare(dragon, false) == null) return;
        DragonDamageAttribution.Attacker attacker = attribution.attacker(event);
        if (attacker == null) return;
        hits.add(new PendingHit(event, dragon.getUniqueId(), attacker, dragon.getHealth()));
        if (!confirmationScheduled) {
            confirmationScheduled = true;
            plugin.getServer().getScheduler().runTask(plugin, this::confirmHits);
        }
    }

    private void confirmHits() {
        confirmationScheduled = false;
        List<PendingHit> pending = List.copyOf(hits);
        hits.clear();
        for (PendingHit hit : pending) {
            if (hit.event().isCancelled()) continue;
            double damage = hit.event().getFinalDamage();
            if (!Double.isFinite(damage) || damage <= 0) continue;
            // Use this hit's original HP, never the HP of a later hit or regeneration tick.
            damage = Math.min(damage, Math.max(0, hit.healthBefore()));
            if (damage <= 0) continue;
            DamageKey key = new DamageKey(hit.dragon(), hit.attacker().playerId());
            PendingDamage previous = unsavedDamage.get(key);
            double combined = damage + (previous == null ? 0 : previous.damage());
            try {
                fights.recordDamage(key.dragon(), key.player(), hit.attacker().name(), combined);
                unsavedDamage.remove(key);
            } catch (SQLException ex) {
                unsavedDamage.put(key, new PendingDamage(hit.attacker().name(), combined));
                plugin.getLogger().warning("Odłożono zapis obrażeń smoka do ponowienia: " + ex.getMessage());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof EnderDragon dragon)
                || dragon.getWorld().getEnvironment() != World.Environment.THE_END
                || completed.contains(dragon.getUniqueId()) || deaths.containsKey(dragon.getUniqueId())) return;
        // Queue before any database operation so a temporary SQL failure cannot lose the death.
        deaths.put(dragon.getUniqueId(), new PendingDeath(event, dragon.getWorld().getUID(),
                dragon.getWorld().getName(), clock.instant(), eggLocation(dragon),
                plugin.getServer().getCurrentTick(), settings, active.containsKey(dragon.getUniqueId())));
        // The cancellable event precedes the DYING phase. Check its final result on the next tick.
        plugin.getServer().getScheduler().runTask(plugin, this::finishDeaths);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanillaEgg(DragonEggFormEvent event) {
        if (event.isCancelled() || event.getBlock().getWorld().getEnvironment() != World.Environment.THE_END) return;
        DragonBattle battle = event.getDragonBattle();
        if (battle == null) return;
        EnderDragon dragon = battle.getEnderDragon();
        try {
            boolean managed;
            if (dragon != null) {
                UUID id = dragon.getUniqueId();
                PendingDeath pending = deaths.get(id);
                boolean pendingManaged = pending != null && !pending.event().isCancelled()
                        && (pending.settings().enabled() || pending.tracked());
                managed = active.containsKey(id) || completed.contains(id) || pendingManaged
                        || fights.activeFight(id).isPresent() || fights.findKillByDragonId(id).isPresent();
            } else {
                // /kill can remove the entity before its battle forms the egg in the same tick.
                UUID world = event.getBlock().getWorld().getUID();
                int tick = plugin.getServer().getCurrentTick();
                managed = deaths.values().stream().anyMatch(death -> death.tick() == tick
                        && death.worldId().equals(world) && !death.event().isCancelled()
                        && (death.settings().enabled() || death.tracked()));
            }
            if (managed) event.setCancelled(true);
        } catch (SQLException ex) {
            plugin.getLogger().warning("Nie sprawdzono domyślnego jajka smoka: " + ex.getMessage());
        }
    }

    @EventHandler public void onRemove(EntityRemoveEvent event) {
        if (event.getEntity() instanceof EnderDragon) active.remove(event.getEntity().getUniqueId());
    }

    void tick() { finishDeaths(); deliverEggs(); }

    private void flushDamage() {
        for (Map.Entry<DamageKey, PendingDamage> entry : List.copyOf(unsavedDamage.entrySet())) {
            try {
                fights.recordDamage(entry.getKey().dragon(), entry.getKey().player(), entry.getValue().name(), entry.getValue().damage());
                unsavedDamage.remove(entry.getKey());
            } catch (SQLException ex) { plugin.getLogger().warning("Zapis obrażeń smoka nadal oczekuje: " + ex.getMessage()); }
        }
    }

    private void finishDeaths() {
        confirmHits();
        flushDamage();
        for (Map.Entry<UUID, PendingDeath> entry : List.copyOf(deaths.entrySet())) {
            UUID dragonId = entry.getKey(); PendingDeath death = entry.getValue();
            if (death.event().isCancelled()) { deaths.remove(dragonId); continue; }
            if (unsavedDamage.keySet().stream().anyMatch(key -> key.dragon().equals(dragonId))) continue;
            try {
                Optional<DragonFightStore.Fight> saved = fights.activeFight(dragonId);
                if (saved.isEmpty() && fights.findKillByDragonId(dragonId).isEmpty()) {
                    if (!death.settings().enabled()) { deaths.remove(dragonId); continue; }
                    fights.begin(death.worldId(), death.worldName(), dragonId,
                            death.settings()::healthForLevel, death.time());
                }
                Optional<DragonFightStore.KillRecord> result = fights.finish(dragonId, death.time(), death.location());
                deaths.remove(dragonId); active.remove(dragonId); completed.add(dragonId);
                result.ifPresent(this::announce);
            } catch (SQLException ex) {
                plugin.getLogger().warning("Zakończenie walki smoka oczekuje na zapis: " + ex.getMessage());
            }
        }
    }

    private void announce(DragonFightStore.KillRecord kill) {
        try {
            for (Component line : summary(kill)) plugin.getServer().broadcast(line);
        } catch (RuntimeException ex) { plugin.getLogger().warning("Nie wyświetlono podsumowania smoka: " + ex.getMessage()); }
    }

    static List<Component> summary(DragonFightStore.KillRecord kill) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text("Smok Endu [Poziom " + kill.level() + "] został pokonany!", NamedTextColor.LIGHT_PURPLE));
        if (kill.participants().isEmpty()) lines.add(Component.text("Brak przypisanych obrażeń graczy.", NamedTextColor.GRAY));
        else {
            lines.add(Component.text("Uczestnicy i udział w obrażeniach graczy:", NamedTextColor.GOLD));
            int position = 1;
            for (DragonFightStore.Participant participant : kill.participants()) {
                lines.add(Component.text(position++ + ". " + participant.name(), NamedTextColor.WHITE)
                        .append(Component.text(String.format(Locale.forLanguageTag("pl-PL"), ": %.1f DMG (%.1f%%)",
                                participant.damage(), participant.percent()), NamedTextColor.AQUA)));
            }
        }
        lines.add(Component.text("Trofeum tej walki: Jajo smoka Endu #" + kill.eggNumber(), NamedTextColor.LIGHT_PURPLE));
        return List.copyOf(lines);
    }

    private DragonFightStore.EggLocation eggLocation(EnderDragon dragon) {
        World world = dragon.getWorld();
        DragonBattle battle = dragon.getDragonBattle();
        Location portal = battle == null ? null : battle.getEndPortalLocation();
        Location target;
        if (portal != null && world.equals(portal.getWorld())) {
            // Outside the portal opening so the dropped trophy does not immediately teleport away.
            int x = portal.getBlockX() + 4, z = portal.getBlockZ();
            double y = Math.max(portal.getY() + 1.25, world.getHighestBlockYAt(x, z) + 1.25);
            target = new Location(world, x + 0.5, Math.min(world.getMaxHeight() - 1, y), z + 0.5);
        } else target = dragon.getLocation().clone();
        return new DragonFightStore.EggLocation(world.getUID(), target.getX(), target.getY(), target.getZ());
    }

    private void deliverEggs() {
        try {
            for (DragonFightStore.KillRecord kill : fights.pendingEggs()) deliverEgg(kill);
        } catch (SQLException ex) { plugin.getLogger().warning("Nie odczytano oczekujących jaj smoka: " + ex.getMessage()); }
    }

    private void deliverEgg(DragonFightStore.KillRecord kill) {
        World world = plugin.getServer().getWorld(kill.eggLocation().worldId());
        if (world == null) return;
        Entity dragon = plugin.getServer().getEntity(kill.dragonId());
        // A lethal hit is followed by flying to the podium and the death animation.
        if (dragon != null && dragon.isValid()) return;
        DragonFightStore.EggLocation position = kill.eggLocation();
        Location location = new Location(world, position.x(), position.y(), position.z());
        if (!world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) return;
        Item spawned = null;
        try {
            // If a world save retained the item before a restart, adopt that same numbered trophy.
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (item.isValid() && eggs.eggNumber(item).orElse(-1) == kill.eggNumber()) {
                    fights.markEggDelivered(kill.eggNumber());
                    return;
                }
            }
            spawned = world.dropItem(location, eggs.createEgg(kill), item -> eggs.tagItemEntity(item, kill));
            if (spawned == null || !spawned.isValid() || spawned.isDead()) return;
            if (spawned.getItemStack().getAmount() != 1 || eggs.eggNumber(spawned).orElse(-1) != kill.eggNumber()) {
                spawned.remove();
                return;
            }
            if (!fights.markEggDelivered(kill.eggNumber())) spawned.remove();
        } catch (SQLException | RuntimeException ex) {
            if (spawned != null && spawned.isValid()) spawned.remove();
            plugin.getLogger().warning("Jajo smoka #" + kill.eggNumber() + " czeka na ponowienie dostawy: " + ex.getMessage());
        }
    }

    void close() {
        if (pulse != null) pulse.cancel();
        finishDeaths();
        eggs.close();
    }
}
