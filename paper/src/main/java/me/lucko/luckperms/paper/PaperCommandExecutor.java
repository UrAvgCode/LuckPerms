/*
 * This file is part of LuckPerms, licensed under the MIT License.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  Permission is hereby granted, free of charge, to any person obtaining a copy
 *  of this software and associated documentation files (the "Software"), to deal
 *  in the Software without restriction, including without limitation the rights
 *  to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 *  copies of the Software, and to permit persons to whom the Software is
 *  furnished to do so, subject to the following conditions:
 *
 *  The above copyright notice and this permission notice shall be included in all
 *  copies or substantial portions of the Software.
 *
 *  THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 *  IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 *  FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 *  AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 *  LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 *  OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 *  SOFTWARE.
 */

package me.lucko.luckperms.paper;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.lucko.luckperms.common.command.CommandManager;
import me.lucko.luckperms.common.command.utils.ArgumentTokenizer;
import me.lucko.luckperms.common.config.ConfigKeys;
import me.lucko.luckperms.common.sender.Sender;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

import java.util.Collections;
import java.util.List;
import java.util.ListIterator;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public class PaperCommandExecutor extends CommandManager implements Listener {
    private final LPPaperPlugin plugin;

    public PaperCommandExecutor(LPPaperPlugin plugin) {
        super(plugin);
        this.plugin = plugin;
    }

    public void register() {
        this.plugin.getLoader().getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(createCommand(), "Manage permissions", Collections.singletonList("lp"));
        });
        this.plugin.getBootstrap().getServer().getPluginManager().registerEvents(this, this.plugin.getLoader());
    }

    LiteralCommandNode<CommandSourceStack> createCommand() {
        return Commands.literal("luckperms")
                .requires(source -> hasPermissionForAny(this.plugin.getSenderFactory().wrap(source.getSender())))
                .executes(this::execute)
                .then(Commands.argument("args", StringArgumentType.greedyString())
                        .suggests(this::suggest)
                        .executes(this::execute))
                .build();
    }

    private int execute(CommandContext<CommandSourceStack> context) {
        final CommandSender source = context.getSource().getSender();
        final Sender sender = this.plugin.getSenderFactory().wrap(source);
        final String input = context.getInput().substring(context.getRange().getStart());

        final int firstSpace = input.indexOf(' ');
        final String label = firstSpace < 0 ? input : input.substring(0, firstSpace);
        final String args = firstSpace < 0 ? "" : input.substring(firstSpace + 1);

        executeCommand(sender, label, resolveSelectors(source, ArgumentTokenizer.EXECUTE.tokenizeInput(args)));
        return Command.SINGLE_SUCCESS;
    }

    private CompletableFuture<Suggestions> suggest(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        final Sender sender = this.plugin.getSenderFactory().wrap(context.getSource().getSender());
        final List<String> arguments = ArgumentTokenizer.TAB_COMPLETE.tokenizeInput(builder.getRemaining());

        int offset = builder.getInput().length();
        if (!arguments.isEmpty()) {
            offset -= arguments.get(arguments.size() - 1).length();
        }

        final SuggestionsBuilder completions = builder.createOffset(offset);
        return CompletableFuture.supplyAsync(() -> {
            for (String completion : tabCompleteCommand(sender, arguments)) {
                completions.suggest(completion);
            }
            return completions.build();
        }, this.plugin.getBootstrap().getScheduler().async());
    }

    private List<String> resolveSelectors(CommandSender sender, List<String> args) {
        if (!this.plugin.getConfiguration().get(ConfigKeys.RESOLVE_COMMAND_SELECTORS)) {
            return args;
        }

        for (ListIterator<String> it = args.listIterator(); it.hasNext(); ) {
            String arg = it.next();
            if (arg.isEmpty() || arg.charAt(0) != '@') {
                continue;
            }

            List<Player> matchedPlayers;
            try {
                matchedPlayers = this.plugin.getBootstrap().getServer().selectEntities(sender, arg).stream()
                        .filter(e -> e instanceof Player)
                        .map(e -> (Player) e)
                        .collect(Collectors.toList());
            } catch (IllegalArgumentException e) {
                this.plugin.getLogger().warn("Error parsing selector '" + arg + "' for " + sender + " executing " + args, e);
                continue;
            }

            if (matchedPlayers.isEmpty()) {
                continue;
            }

            if (matchedPlayers.size() > 1) {
                this.plugin.getLogger().warn("Error parsing selector '" + arg + "' for " + sender + " executing " + args +
                        ": ambiguous result (more than one player matched) - " + matchedPlayers);
                continue;
            }

            Player player = matchedPlayers.get(0);
            it.set(player.getUniqueId().toString());
        }

        return args;
    }
}
