package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import lombok.Getter;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public abstract class BaseSubCommand extends BaseMainCommand {

    @Getter protected final String usage;

    public BaseSubCommand(RuntimePlugin plugin, String commandName) {
        this(plugin, commandName, "", "");
    }

    public BaseSubCommand(
            RuntimePlugin plugin, String commandName, String description, String usage) {
        this(plugin, commandName, description, usage, "");
    }

    public BaseSubCommand(
            RuntimePlugin plugin,
            String commandName,
            String description,
            String usage,
            String permission) {
        super(plugin, commandName, description, permission);
        this.usage = usage;
    }

    @Override
    public boolean isLeaf() {
        return true;
    }

    /** Sends the usage hint for this command, e.g. when arguments are missing or invalid. */
    protected void sendUsage(@NotNull CommandSender sender) {
        if (usage == null || usage.isEmpty()) return;
        sender.sendMessage(
                LegacyText.translateColorCodes(
                        AdminMessages.COMMAND_USAGE
                                .replace("%usage%", usage)
                                .replace("%description%", description == null ? "" : description)));
    }

    /**
     * Prefix-filter a dynamic candidate list using the same case-insensitive rules as the command
     * tree.
     */
    protected List<String> complete(@NotNull List<String> candidates, @NotNull String prefix) {
        return filterStartsWith(candidates, prefix);
    }

    public abstract boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args);

    @Nullable
    public abstract List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args);
}
