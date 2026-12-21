package work.nekow.axiombreaker.grasp

import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.network.PacketDistributor
import work.nekow.axiombreaker.Stasis
import work.nekow.axiombreaker.Targeting
import kotlin.math.sqrt

internal object GraspStrike {
    fun fire(grip: GraspGrip, amount: Int) {
        val player = grip.player
        val level = grip.level
        if (!grip.valid()) return
        val mark = grip.mark
        val start = Grasp.core(grip.focus, amount, mark.total)
        val eye = player.eyePosition
        val hit = Grasp.ray(player, Grasp.REACH, mark.cells.keys)
        var end = hit.location
        var impact = hit.type == HitResult.Type.BLOCK
        // The crosshair, not the line from the lifted core, chooses the target.
        for (part in level.getEntities(player, AABB(eye, end).inflate(1.0)) { it.isPickable }) {
            val target = Targeting.owner(part) ?: continue
            if (!Targeting.eligible(player, target) || !grip.sight.valid(part.blockPosition())) continue
            val box = part.boundingBox.inflate(.15)
            end = if (box.contains(eye)) eye else box.clip(eye, end).orElse(null) ?: continue
            impact = true
        }
        val shot = GraspShot(player.uuid, start, end, amount, impact)
        for (viewer in level.players()) {
            if (viewer === player || viewer.position().distanceToSqr(end) < 384.0 * 384.0 ||
                viewer.position().distanceToSqr(start) < 192.0 * 192.0)
                PacketDistributor.sendToPlayer(viewer, shot)
        }
        val power = Grasp.power(amount)
        val radius = Grasp.blastRadius(amount) * 1.12
        val width = .85 + 1.65 * power
        val source = level.damageSources().indirectMagic(player, player)
        val hitIds = mutableSetOf<Int>()
        for (part in level.getEntities(player, AABB(start, end).inflate(radius)) { it.isPickable }) {
            if (!grip.valid()) break
            val target = Targeting.owner(part) ?: continue
            val box = part.boundingBox
            val beam = box.inflate(width)
            val dist = sqrt(box.distanceToSqr(end))
            if (dist > radius && !beam.contains(start) && beam.clip(start, end).isEmpty) continue
            if (!grip.sight.valid(part.blockPosition()) || Stasis.held(target) ||
                !Targeting.eligible(player, target) || target.isInvulnerableTo(level, source) || !hitIds.add(target.id)) continue
            // Even a single cubic metre is a catastrophic discharge. More
            // matter broadens the blast without scaling world edits linearly.
            val strength = if (beam.contains(start) || beam.clip(start, end).isPresent) 1.0 else 1.0 - .68 * dist / radius
            val damage = ((128.0 + 1372.0 * (power - .24) / .76) * strength).toFloat()
            if (target is EnderDragon) {
                target.head.hurtServer(level, source, damage)
                continue
            }
            if (!target.hurtServer(level, source, damage) || target.level() !== level) continue
            Stasis.refreshBoss(target)
            if (!target.isAlive || target.isPassenger) continue
            val direction = if (dist <= radius) target.boundingBox.center.subtract(end) else end.subtract(start)
            val push = direction.normalize().scale((1.3 + 1.9 * power) * strength)
            target.push(push.x, if (target is Player) .0 else (push.y + .55).coerceIn(.3, 1.5), push.z)
            target.needsSync = true
            if (target is ServerPlayer) target.connection.send(ClientboundSetEntityMotionPacket(target))
        }
        if (impact && grip.valid()) GraspTerrain.crater(grip, end, amount)
    }
}
