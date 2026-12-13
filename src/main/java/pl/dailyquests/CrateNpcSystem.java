package pl.dailyquests;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import java.io.File;
import java.util.*;

public final class CrateNpcSystem implements Listener {
 private final DailyQuestsPlugin plugin; private final CrateSystem crates; private final NamespacedKey key; private final File file;
 private final Set<UUID> playersInRange = new HashSet<>();
 private final Map<UUID,Long> lastAmbientMessage = new HashMap<>();
 private static final long AMBIENT_COOLDOWN_MS = 20_000L;
 private final Map<UUID, Long> lastWarning = new HashMap<>();
 private final Random random = new Random();
 private static final String[] AMBIENT_LINES = {
  "Podejdź, podejdź! Już od 10 gwiazdek możesz spróbować szczęścia!",
  "Słyszałem, że ktoś ostatnio wyciągnął LEGENDARY... Może dziś szczęście wybierze ciebie?",
  "Nie chomikuj gwiazdek, młody! Niech pracują na wielką wygraną!",
  "Masz 10 gwiazdek? Możesz zacząć od tańszej skrzyni albo uzbierać na premium!",
  "Jedno losowanie dzieli cię od pięknej historii. Albo przynajmniej od ciekawej przygody!",
  "Podobno szczęście sprzyja odważnym. Ja nic nie sugeruję... ale skrzynka jest tuż obok.",
  "No dalej, bohaterze! Sprawdź, czy dziś wylosujesz coś COMMON, czy może prawdziwy rarytas!",
  "Gwiazdkami można płacić, ale emocji nie da się kupić... chyba że za 10 albo 20 gwiazdek!",
  "Co tak stoisz? Skrzynia sama się nie otworzy, a ja nie będę tu stał do emerytury!",
  "Widzę w twoich oczach głód bogactwa. Spokojnie, mam na to bardzo drogie lekarstwo!",
  "Nie gap się na mnie, tylko na skrzynię. To ona ma dziś szansę cię uszczęśliwić!",
  "Słyszałem, że oszczędzasz gwiazdki. Urocze. Prawie tak urocze jak twoja wiara w szczęście!",
  "Przyszedłeś po skarb czy tylko podziwiać moją nienaganną służbową postawę?"
 };
 private static final String[] GREETINGS = {
  "Witaj, szczęściarzu! Twoje gwiazdki mogą dziś zamienić się w prawdziwy skarb.",
  "Oho, nowa twarz przy skarbcu! Masz ochotę sprawdzić, co dziś kryje skrzynia?",
  "Podejdź bliżej! Skrzynie czekają już od 10 gwiazdek. Kto wie, co wypadnie?",
  "Witaj, młody hazardzisto! Pokażmy losowi, kto tu dziś rządzi!",
  "Mam przeczucie, że dziś komuś dopisze szczęście... Może właśnie tobie?",
  "No proszę, ktoś odważny! Oby zawartość sakiewki była równie imponująca jak pewność siebie.",
  "Witaj! Wyglądasz na kogoś, kto lubi ryzyko. Albo po prostu nie umie oszczędzać.",
  "Dla ciebie otworzyłbym nawet drugą skrzynię... ale regulamin pozwala tylko na tę jedną.",
  "Nie obiecuję miłości, bogactwa ani wiecznej chwały. Ale mogę obiecać animację ruletki!",
  "Z takim urokiem osobistym powinieneś mieć już LEGENDARY. Niestety, tu liczy się los!"
 };
 CrateNpcSystem(DailyQuestsPlugin plugin, CrateSystem crates) { this.plugin=plugin; this.crates=crates; key=new NamespacedKey(plugin,"crate_npc"); file=new File(plugin.getDataFolder(),"crate_npc.yml"); restore(); startAmbientTask(); }
 private void startAmbientTask() {
  Bukkit.getScheduler().runTaskTimer(plugin, () -> {
   if(!file.exists()) { playersInRange.clear(); return; }
   YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
   if(y==null) { playersInRange.clear(); return; }
   World world=Bukkit.getWorld(y.getString("world",""));
   if(world==null || !y.contains("x")) { playersInRange.clear(); return; }
   UUID npcId;
   try { npcId=UUID.fromString(y.getString("uuid","")); }
   catch(IllegalArgumentException ex) { playersInRange.clear(); return; }
   Entity entity=Bukkit.getEntity(npcId);
   if(!(entity instanceof Villager villager) || !villager.isValid()
      || !villager.getPersistentDataContainer().has(key,PersistentDataType.BYTE)) { playersInRange.clear(); return; }
   Location anchor=loc(y,world);
   villager.setVelocity(new Vector(0,0,0));
   if(villager.getWorld()!=world || villager.getLocation().distanceSquared(anchor)>0.0025) villager.teleport(anchor);
   if(villager.getWorld()!=world) { playersInRange.clear(); return; }

   Player nearest=null;
   double nearestDistance=Double.MAX_VALUE;
   for(Player player:world.getPlayers()) {
    double distance=player.getLocation().distanceSquared(villager.getLocation());
    if(distance<nearestDistance) { nearest=player; nearestDistance=distance; }
   }
   if(nearest!=null) {
    Location npcLocation=villager.getLocation();
    Location playerLocation=nearest.getLocation();
    double dx=playerLocation.getX()-npcLocation.getX();
    double dz=playerLocation.getZ()-npcLocation.getZ();
    if(dx*dx+dz*dz>0.0001) {
     float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
     villager.setRotation(yaw,0.0f);
    }
   }

   Set<UUID> nearbyNow=new HashSet<>();
   for(Player player:world.getPlayers()) {
    if(player.getLocation().distanceSquared(villager.getLocation())>36.0) continue;
    UUID id=player.getUniqueId();
    nearbyNow.add(id);
    if(playersInRange.add(id)) {
     long now=System.currentTimeMillis();
     if(now-lastAmbientMessage.getOrDefault(id,0L)>=AMBIENT_COOLDOWN_MS) {
      lastAmbientMessage.put(id,now);
      String line=AMBIENT_LINES[random.nextInt(AMBIENT_LINES.length)];
      player.sendMessage(ChatColor.LIGHT_PURPLE+"Strażnik Skarbca"+ChatColor.DARK_GRAY+" » "+ChatColor.YELLOW+line);
      player.playSound(player.getLocation(),Sound.BLOCK_NOTE_BLOCK_CHIME,0.55f,1.35f);
     }
    }
   }
   playersInRange.retainAll(nearbyNow);
  },20L,10L);
 }
 private void configure(Villager v, String name) {
  if(v.isInsideVehicle()) v.leaveVehicle();
  v.setAI(false); v.setInvulnerable(true); v.setPersistent(true); v.setRemoveWhenFarAway(false); v.setCollidable(false); v.setCanPickupItems(false); v.setProfession(Villager.Profession.CLERIC);
  v.setCustomName(ChatColor.GOLD+"✦ "+ChatColor.LIGHT_PURPLE+ChatColor.translateAlternateColorCodes('&',name)+ChatColor.GOLD+" ✦"); v.setCustomNameVisible(true); v.getPersistentDataContainer().set(key,PersistentDataType.BYTE,(byte)1);
 }
 private void restore() {
  if(!file.exists()) return;
  YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
  if(y==null) return;
  World w=Bukkit.getWorld(y.getString("world",""));
  if(w==null||!y.contains("x")) return;

  Location location=loc(y,w);
  w.getChunkAt(location).load();
  String savedId=y.getString("uuid","");
  Entity keep=null;
  try {
   if(!savedId.isBlank()) keep=Bukkit.getEntity(UUID.fromString(savedId));
  } catch(IllegalArgumentException ignored) {}

  // Older restarts could leave several tagged villagers at the saved location.
  // Keep the canonical UUID when possible; otherwise keep the nearest tagged NPC.
  List<Entity> tagged=new ArrayList<>();
  for(World world:Bukkit.getWorlds()) {
   for(Entity entity:world.getEntities()) {
    if(entity.getPersistentDataContainer().has(key,PersistentDataType.BYTE)) tagged.add(entity);
   }
  }
  if(!(keep instanceof Villager) || !keep.isValid() || !keep.getPersistentDataContainer().has(key,PersistentDataType.BYTE)) {
   keep=tagged.stream()
    .filter(entity->entity instanceof Villager && entity.isValid() && entity.getWorld().equals(w))
    .min(Comparator.comparingDouble(entity->entity.getLocation().distanceSquared(location)))
    .orElse(null);
  }
  for(Entity entity:tagged) {
   if(keep==null || !entity.getUniqueId().equals(keep.getUniqueId())) entity.remove();
  }

  if(keep instanceof Villager villager && villager.isValid()) {
   configure(villager,y.getString("name","Strażnik Skarbca"));
   villager.teleport(location);
   y.set("uuid",villager.getUniqueId().toString());
   save(y);
   return;
  }

  Villager villager=(Villager)w.spawnEntity(location,EntityType.VILLAGER);
  configure(villager,y.getString("name","Strażnik Skarbca"));
  y.set("uuid",villager.getUniqueId().toString());
  save(y);
 }
 boolean spawnAt(Location l) {
  if(l.getWorld()==null) return false;
  YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
  if(y==null) return false;
  World previous=Bukkit.getWorld(y.getString("world",""));
  if(previous!=null && y.contains("x")) previous.getChunkAt(loc(y,previous)).load();
  String name=y.getString("name","Strażnik Skarbca");
  Villager v=(Villager)l.getWorld().spawnEntity(l,EntityType.VILLAGER);
  configure(v,name);
  y.set("name",name); y.set("world",l.getWorld().getName()); y.set("x",l.getX()); y.set("y",l.getY()); y.set("z",l.getZ());
  y.set("yaw",l.getYaw()); y.set("pitch",l.getPitch()); y.set("uuid",v.getUniqueId().toString());
  if(!save(y)) { v.remove(); return false; }
  for(World world:Bukkit.getWorlds()) for(Entity other:world.getEntities())
   if(!other.getUniqueId().equals(v.getUniqueId()) && other.getPersistentDataContainer().has(key,PersistentDataType.BYTE)) other.remove();
  playersInRange.clear();
  return true;
 }
 void renameNpc(String name, java.util.function.Consumer<String> reply) {
  if(!file.exists()) { reply.accept(ChatColor.RED+"Strażnik Skarbca nie został jeszcze postawiony."); return; }
  YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
  if(y==null) { reply.accept(ChatColor.RED+"Nie można odczytać ustawień NPC. Plik pozostał bez zmian."); return; }
  World world=Bukkit.getWorld(y.getString("world",""));
  if(world!=null && y.contains("x")) world.getChunkAt(loc(y,world)).load();
  Entity entity=null;
  try { String id=y.getString("uuid",""); if(!id.isBlank()) entity=Bukkit.getEntity(UUID.fromString(id)); }
  catch(IllegalArgumentException ignored) {}
  if(!(entity instanceof Villager villager) || !villager.isValid()) {
   reply.accept(ChatColor.RED+"Nie znaleziono Strażnika Skarbca. Spróbuj ponownie po jego odtworzeniu."); return;
  }
  y.set("name",name); if(!save(y)) { reply.accept(ChatColor.RED+"Nie udało się zapisać nazwy NPC."); return; }
  villager.setCustomName(ChatColor.GOLD+"✦ "+ChatColor.LIGHT_PURPLE+ChatColor.translateAlternateColorCodes('&',name)+ChatColor.GOLD+" ✦");
  villager.setCustomNameVisible(true);
  reply.accept(ChatColor.GREEN+"Zmieniono nazwę NPC na: "+ChatColor.translateAlternateColorCodes('&',name));
 }
 @EventHandler public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
  playersInRange.remove(event.getPlayer().getUniqueId());
  lastAmbientMessage.remove(event.getPlayer().getUniqueId());
  lastWarning.remove(event.getPlayer().getUniqueId());
 }
 boolean remove() {
  YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
  if(y==null) return false;
  World world=Bukkit.getWorld(y.getString("world",""));
  if(world!=null && y.contains("x")) world.getChunkAt(loc(y,world)).load();
  if(file.exists() && !file.delete()) { plugin.getLogger().warning("Nie można usunąć " + file.getName()); return false; }
  for(World w:Bukkit.getWorlds()) for(Entity e:w.getEntities()) if(e.getPersistentDataContainer().has(key,PersistentDataType.BYTE)) e.remove();
  playersInRange.clear();
  return true;
 }
 void teleport(Player p) {
  YamlConfiguration y=NpcStateFiles.load(file,plugin.getLogger());
  if(y==null) { p.sendMessage(ChatColor.RED+"Nie można odczytać ustawień Strażnika Skarbca."); return; }
  World w=Bukkit.getWorld(y.getString("world",""));
  if(w==null||!y.contains("x")) { p.sendMessage(ChatColor.RED+"Strażnik Skarbca nie został jeszcze postawiony."); return; }
  Location l=loc(y,w); w.getChunkAt(l).load(); p.teleport(l);
 }
 private Location loc(YamlConfiguration y,World w) { return new Location(w,y.getDouble("x"),y.getDouble("y"),y.getDouble("z"),(float)y.getDouble("yaw"),(float)y.getDouble("pitch")); }
 private boolean save(YamlConfiguration y) { return NpcStateFiles.save(y,file,plugin.getLogger()); }
 @EventHandler public void onInteract(PlayerInteractEntityEvent e) {
  if(!e.getRightClicked().getPersistentDataContainer().has(key,PersistentDataType.BYTE)) return;
  e.setCancelled(true);
  if(e.getHand()!=EquipmentSlot.HAND) return;
  Player p=e.getPlayer(); p.playSound(p.getLocation(),Sound.BLOCK_CHEST_OPEN,0.8f,1.1f);
  String greeting=GREETINGS[random.nextInt(GREETINGS.length)];
  p.sendMessage(ChatColor.LIGHT_PURPLE+"Strażnik Skarbca"+ChatColor.DARK_GRAY+" » "+ChatColor.YELLOW+greeting);
  p.sendMessage(ChatColor.GRAY+"» "+ChatColor.YELLOW+"Skrzynia zwykła: 10 ★ | Premium: 20 ★. "+ChatColor.GRAY+"Sprawdź szanse w skrzynce!");
  crates.open(p);
 }
 @EventHandler public void onNpcMount(EntityMountEvent e) {
  if(!e.getEntity().getPersistentDataContainer().has(key,PersistentDataType.BYTE)
    && !e.getMount().getPersistentDataContainer().has(key,PersistentDataType.BYTE)) return;
  e.setCancelled(true);
 }
 @EventHandler public void onDamage(EntityDamageEvent e) {
  if(!e.getEntity().getPersistentDataContainer().has(key,PersistentDataType.BYTE)) return;
  e.setCancelled(true);
  if(e instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player player) {
   long now=System.currentTimeMillis();
   if(now-lastWarning.getOrDefault(player.getUniqueId(),0L)>=2500L) {
    lastWarning.put(player.getUniqueId(),now);
    String[] lines={
     "Ej! Łapy precz od skarbca! Pilnuję tu czegoś cenniejszego niż twoje diamenty.",
     "Ostrożnie, przyjacielu! Ta zbroja jest na służbie, nie na próbę wytrzymałości.",
     "Ha! Myślisz, że pięścią otworzysz skarbiec? Do tego potrzeba gwiazdek!",
     "Spokojnie, młody! Jeśli masz tyle energii, wydaj ją na zdobywanie gwiazdek.",
     "Jeszcze jeden taki cios, a każę ci płacić za naprawę mojego hełmu!",
     "Oho, mocny w pięściach, a gwiazdek pewnie znowu brak!",
     "To ma być cios? Moja babcia mocniej puka do drzwi!",
     "Nie próbuj mnie poderwać pięściami. Mam bardzo wybredny gust!",
     "Spokojnie, przystojniaku. Najpierw naucz się celować, potem negocjuj ze skarbcem.",
     "Tak się nie zdobywa mojego numeru. Spróbuj może z dwudziestoma gwiazdkami!",
     "Auć! I pomyśleć, że przed chwilą wydawałeś się całkiem sympatyczny.",
     "Jeszcze raz mnie szturchniesz, a wpiszę cię na czarną listę skarbca!"
    };
    player.sendMessage(ChatColor.LIGHT_PURPLE+"Strażnik Skarbca"+ChatColor.DARK_GRAY+" » "+ChatColor.YELLOW+lines[random.nextInt(lines.length)]);
    player.playSound(player.getLocation(),Sound.BLOCK_NOTE_BLOCK_BASS,0.65f,0.85f);
   }
  }
 }
}