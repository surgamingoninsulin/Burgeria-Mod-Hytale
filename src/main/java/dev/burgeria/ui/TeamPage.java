package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import dev.burgeria.game.Burgerias;

import java.util.List;
import java.util.UUID;

/**
 * Licence Book, Multiplayer tab (Burgeria/TeamPage.ui): run a Burgeria together. Invite any online player (as many
 * as you like); they join from their own book. Team members share counters, licences, earnings, reviews and their
 * place in the ranking. The owner can remove members; anyone can leave (and gets a Burgeria of their own again).
 * Removing someone and leaving ask for a second click.
 */
public class TeamPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/TeamPage.ui";

    private String notice = "";
    /** A remove / leave waiting for its confirming second click. */
    private String confirm;

    public TeamPage(PlayerRef player) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        Book.bindTabs(events, "Value");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Leave", EventData.of("Action", "Leave"), false);
        fill(cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fill(UICommandBuilder cmd, UIEventBuilder events) {
        Burgerias b = Book.burgerias;
        UUID me = playerRef.getUuid();
        Burgerias.Team t = b.teamOf(me, playerRef.getUsername());
        boolean owner = t.owner().equals(me);
        List<UUID> members = t.members();

        cmd.set("#TeamName.Text", t.name() + "  -  " + members.size() + (members.size() == 1 ? " person" : " people"));
        cmd.set("#TeamHelp.Text", owner
                ? (members.size() == 1 ? "You run this Burgeria alone. Invite players on the right to run it together."
                : "You own this Burgeria. Click a member to remove them.")
                : "Owner: " + b.nameOf(t.owner()) + ". You share its counters, licences, earnings and reviews.");

        cmd.clear("#Members");
        int i = 0;
        for (UUID m : members) {
            String info = m.equals(t.owner()) ? "Owner" : "Member";
            if (m.equals(me)) info += " (you)";
            else if (owner) info = "Kick".equals(confirmKind()) && m.toString().equals(confirmValue()) ? "click again to remove" : "click to remove";
            Book.row(cmd, "#Members", i, b.nameOf(m), info);
            if (owner && !m.equals(me)) {
                events.addEventBinding(CustomUIEventBindingType.Activating, "#Members[" + i + "]",
                        new EventData().append("Action", "Kick").append("Value", m.toString()), false);
            }
            i++;
        }

        cmd.set("#OnlineHelp.Text", "Click a player to invite them to " + t.name() + ". Click again to take the invite back.");
        cmd.clear("#Online");
        i = 0;
        for (PlayerRef p : Universe.get().getPlayers()) {
            if (members.contains(p.getUuid())) continue;
            boolean invited = b.invitesFor(p.getUuid()).stream().anyMatch(x -> x.id().equals(t.id()));
            Book.row(cmd, "#Online", i, p.getUsername(), invited ? "invited - click to withdraw" : "click to invite");
            events.addEventBinding(CustomUIEventBindingType.Activating, "#Online[" + i + "]",
                    new EventData().append("Action", invited ? "Uninvite" : "Invite").append("Value", p.getUuid().toString()), false);
            i++;
        }
        if (i == 0) Book.row(cmd, "#Online", 0, "Nobody else is online.", "");

        cmd.clear("#Invites");
        i = 0;
        for (Burgerias.Team inv : b.invitesFor(me)) {
            Book.row(cmd, "#Invites", i, inv.name(), "click to join");
            events.addEventBinding(CustomUIEventBindingType.Activating, "#Invites[" + i + "]",
                    new EventData().append("Action", "Join").append("Value", inv.id()), false);
            i++;
        }
        if (i == 0) Book.row(cmd, "#Invites", 0, "No invites.", "");

        cmd.set("#Leave.Visible", members.size() > 1);
        cmd.set("#Notice.Text", notice);
    }

    private String confirmKind() { return confirm == null ? null : confirm.substring(0, confirm.indexOf(':')); }

    private String confirmValue() { return confirm == null ? null : confirm.substring(confirm.indexOf(':') + 1); }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        if ("Tab".equals(e.action)) {
            Book.open(e.value, playerRef, ref, store);
            return;
        }
        Burgerias b = Book.burgerias;
        UUID me = playerRef.getUuid();
        String name = playerRef.getUsername();
        String asked = e.action + ":" + (e.value == null ? "" : e.value);
        boolean confirmed = asked.equals(confirm);
        confirm = null;
        switch (e.action) {
            case "Invite" -> {
                UUID target = uuid(e.value);
                PlayerRef p = target == null ? null : Universe.get().getPlayer(target);
                if (p == null) notice = "That player is no longer online.";
                else {
                    notice = b.invite(me, name, target, p.getUsername());
                    tell(p, name + " invited you to run " + b.teamOf(me, name).name() + " together. Open My Team on a Manager PC to join.");
                }
            }
            case "Uninvite" -> {
                UUID target = uuid(e.value);
                notice = target == null ? "" : b.cancelInvite(me, name, target);
            }
            case "Join" -> {
                notice = b.accept(me, name, e.value);
                Burgerias.Team t = b.teamOf(me, name);
                for (UUID m : t.members()) {
                    PlayerRef p = m.equals(me) ? null : Universe.get().getPlayer(m);
                    if (p != null) tell(p, name + " joined " + t.name() + "!");
                }
            }
            case "Kick" -> {
                UUID target = uuid(e.value);
                if (target == null) notice = "";
                else if (!confirmed) {
                    confirm = asked;
                    notice = "Click " + b.nameOf(target) + " again to remove them from your Burgeria.";
                } else {
                    notice = b.kick(me, name, target);
                    PlayerRef p = Universe.get().getPlayer(target);
                    if (p != null) tell(p, "You were removed from " + b.teamOf(me, name).name() + ". You now run a Burgeria of your own.");
                }
            }
            case "Leave" -> {
                if (!confirmed) {
                    confirm = asked;
                    notice = "Press Leave again to leave " + b.teamOf(me, name).name() + ".";
                } else {
                    notice = b.leave(me, name);
                }
            }
            default -> notice = "";
        }
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        fill(cmd, events);
        sendUpdate(cmd, events, false);
    }

    private static void tell(PlayerRef p, String text) {
        try {
            NotificationUtil.sendNotification(p.getPacketHandler(), Message.raw(text), NotificationStyle.Default);
        } catch (RuntimeException ignored) {
            // they went offline
        }
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
