package ink.ziip.championshipscore.api.team;

import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.team.TeamEntrantKind;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.scoreboard.Team;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public class ChampionshipTeam {
    private final Set<UUID> members = ConcurrentHashMap.newKeySet();
    private final Set<UUID> substitutes = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> memberNames = new ConcurrentHashMap<>();
    @Getter private int id;
    @Getter private String name;
    @Getter private String colorName;
    @Getter private String colorCode;
    @Getter private TeamEntrantKind entrantKind;
    @Getter private Team team;

    private final Function<UUID, ChampionshipPlayer> players;

    private ChampionshipTeam() {
        this(0, "", "", "", null);
    }

    protected ChampionshipTeam(int id, String name, String colorName, String colorCode, Team team) {
        this(null, id, name, colorName, colorCode, TeamEntrantKind.HUMAN, Map.of(), Set.of(), team);
    }

    protected ChampionshipTeam(
            int id, String name, String colorName, String colorCode, Set<UUID> members, Team team) {
        this(id, name, colorName, colorCode, team);
        addMembers(members);
    }

    protected ChampionshipTeam(
            int id,
            String name,
            String colorName,
            String colorCode,
            Map<UUID, String> members,
            Team team) {
        this(id, name, colorName, colorCode, members, Set.of(), team);
    }

    protected ChampionshipTeam(
            int id,
            String name,
            String colorName,
            String colorCode,
            Map<UUID, String> members,
            Set<UUID> substitutes,
            Team team) {
        this(
                null,
                id,
                name,
                colorName,
                colorCode,
                TeamEntrantKind.HUMAN,
                members,
                substitutes,
                team);
    }

    ChampionshipTeam(
            PlayerManager players,
            int id,
            String name,
            String colorName,
            String colorCode,
            Map<UUID, String> members,
            Set<UUID> substitutes,
            Team team) {
        this(
                players,
                id,
                name,
                colorName,
                colorCode,
                TeamEntrantKind.HUMAN,
                members,
                substitutes,
                team);
    }

    ChampionshipTeam(
            PlayerManager players,
            int id,
            String name,
            String colorName,
            String colorCode,
            TeamEntrantKind entrantKind,
            Map<UUID, String> members,
            Set<UUID> substitutes,
            Team team) {
        this.id = id;
        this.name = name;
        this.colorName = colorName;
        this.colorCode = colorCode;
        this.entrantKind = Objects.requireNonNullElse(entrantKind, TeamEntrantKind.HUMAN);
        this.team = team;
        // Standalone rosters have no manager cache. Their players belong to this roster.
        this.players =
                players == null
                        ? uuid -> new ChampionshipPlayer(uuid, player -> this)
                        : players::getPlayer;
        members.forEach((uuid, username) -> addMember(uuid, username, substitutes.contains(uuid)));
    }

    public boolean isBotTeam() {
        return entrantKind == TeamEntrantKind.BOT;
    }

    void setEntrantKind(@NotNull TeamEntrantKind entrantKind) {
        this.entrantKind = Objects.requireNonNull(entrantKind, "entrantKind");
    }

    public boolean isSubstitute(@NotNull UUID uuid) {
        return substitutes.contains(uuid);
    }

    protected boolean addMember(@NotNull UUID uuid) {
        return addMember(uuid, "unknown");
    }

    protected boolean addMember(@NotNull UUID uuid, @NotNull String username) {
        return addMember(uuid, username, false);
    }

    protected boolean addMember(@NotNull UUID uuid, @NotNull String username, boolean substitute) {
        memberNames.put(uuid, username);
        if (substitute) substitutes.add(uuid);
        else substitutes.remove(uuid);
        return members.add(uuid);
    }

    protected void addMembers(@NotNull Set<UUID> members) {
        for (UUID uuid : members) {
            addMember(uuid);
        }
    }

    protected boolean deleteMember(@NotNull UUID uuid) {
        memberNames.remove(uuid);
        substitutes.remove(uuid);
        return members.remove(uuid);
    }

    protected boolean deleteMember(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        return deleteMember(uuid);
    }

    public Set<UUID> getMembers() {
        return Set.copyOf(members);
    }

    public List<String> getTeamMemberNameList() {
        return getTeamMemberEntries().stream().map(TeamMemberEntry::getUsername).toList();
    }

    public @org.jetbrains.annotations.Nullable TeamMemberEntry getMemberEntry(UUID id) {
        return members.contains(id)
                ? new TeamMemberEntry(
                        0, id, memberNames.getOrDefault(id, "unknown"), this.id, isSubstitute(id))
                : null;
    }

    /** Returns every member, including offline players. */
    public List<TeamMemberEntry> getTeamMemberEntries() {
        return members.stream()
                .map(this::getMemberEntry)
                .filter(Objects::nonNull)
                .sorted(
                        Comparator.comparing(
                                TeamMemberEntry::getUsername, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public List<UUID> getOfflineMembers() {
        List<UUID> offlineMembers = new ArrayList<>();
        for (UUID uuid : members) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                offlineMembers.add(uuid);
            }
        }

        return offlineMembers;
    }

    public boolean isTeamMember(@NotNull UUID uuid) {
        return members.contains(uuid);
    }

    public boolean isTeamMember(@NotNull Player player) {
        return isTeamMember(player.getUniqueId());
    }

    public boolean isTeamMember(@NotNull OfflinePlayer offlinePlayer) {
        return isTeamMember(offlinePlayer.getUniqueId());
    }

    public List<Player> getOnlinePlayers() {
        List<Player> list = new ArrayList<>();
        for (UUID uuid : members) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                list.add(player);
            }
        }
        return list;
    }

    public List<ChampionshipPlayer> getOnlineCCPlayers() {
        List<ChampionshipPlayer> list = new ArrayList<>();
        for (UUID uuid : members) {
            ChampionshipPlayer championshipPlayer = players.apply(uuid);
            list.add(championshipPlayer);
        }
        return list;
    }

    public void sendMessageToAll(String message) {
        for (ChampionshipPlayer championshipPlayer : getOnlineCCPlayers()) {
            championshipPlayer.sendMessage(message);
        }
    }

    public void sendTitleToAll(String title, String subTitle) {
        for (ChampionshipPlayer championshipPlayer : getOnlineCCPlayers()) {
            championshipPlayer.sendTitle(title, subTitle);
        }
    }

    public void sendActionBarToAll(String message) {
        for (ChampionshipPlayer championshipPlayer : getOnlineCCPlayers()) {
            championshipPlayer.sendActionBar(message);
        }
    }

    public void teleportAllPlayers(Location location) {
        for (Player player : getOnlinePlayers()) {
            player.teleport(location);
        }
    }

    public Material coloredMaterial(String suffix) {
        return Material.getMaterial(colorName.toUpperCase(java.util.Locale.ROOT) + "_" + suffix);
    }

    public ItemStack getWool() {
        Material woolMaterial = coloredMaterial("WOOL");
        if (woolMaterial == null) return null;
        ItemStack wool = new ItemStack(woolMaterial);
        wool.setAmount(64);
        return wool;
    }

    public ItemStack getConcrete() {
        Material concreteMaterial = coloredMaterial("CONCRETE");
        if (concreteMaterial == null) return null;
        ItemStack concrete = new ItemStack(concreteMaterial);
        concrete.setAmount(64);
        return concrete;
    }

    public ItemStack getHelmet() {
        ItemStack item = new ItemStack(Material.LEATHER_HELMET);
        return getItemStack(item);
    }

    @NotNull
    private ItemStack getItemStack(ItemStack item) {
        ItemMeta itemMeta =
                item.hasItemMeta()
                        ? item.getItemMeta()
                        : Bukkit.getItemFactory().getItemMeta(item.getType());
        LeatherArmorMeta leatherArmorMeta = (LeatherArmorMeta) itemMeta;
        if (leatherArmorMeta != null) {
            leatherArmorMeta.setColor(TeamColors.fromHex(colorCode));
            item.setItemMeta(leatherArmorMeta);
        }
        return item;
    }

    public ItemStack getLeggings() {
        ItemStack item = new ItemStack(Material.LEATHER_LEGGINGS);
        return getItemStack(item);
    }

    public ItemStack getBoots() {
        ItemStack item = new ItemStack(Material.LEATHER_BOOTS);
        return getItemStack(item);
    }

    public ItemStack getChestPlate() {
        ItemStack item = new ItemStack(Material.LEATHER_CHESTPLATE);
        return getItemStack(item);
    }

    public String getColoredName() {
        return LegacyText.translateColorCodes(colorCode) + name;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof ChampionshipTeam)) return false;
        ChampionshipTeam other = (ChampionshipTeam) o;
        // DAILY creates one transient team per match and intentionally reuses the visible colour
        // names (red team/green team/...). Those runtime teams must not collide in GameManager's
        // ownership
        // maps merely because they render with the same name. Persisted/formal teams retain the
        // historical name-based identity semantics.
        if (this.id < 0 || other.id < 0) return false;
        return this.name.equals(other.name);
    }

    @Override
    public int hashCode() {
        return id < 0 ? System.identityHashCode(this) : name.hashCode();
    }
}
