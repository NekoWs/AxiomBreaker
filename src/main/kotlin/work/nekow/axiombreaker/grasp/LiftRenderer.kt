package work.nekow.axiombreaker.grasp

import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.blaze3d.vertex.PoseStack
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.block.FluidRenderer
import net.minecraft.client.renderer.block.ModelBlockRenderer
import net.minecraft.client.renderer.block.MovingBlockRenderState
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.resources.Identifier
import net.minecraft.util.context.ContextKey
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.EventBusSubscriber
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import work.nekow.axiombreaker.rift.RiftProjection
import kotlin.math.roundToInt

/** Cache the detached terrain's visible surfaces once. A change in lift
 * height only changes the translation of each visible section. */
@EventBusSubscriber(modid = "axiombreaker", value = [Dist.CLIENT])
internal object LiftRenderer {
    private val air = Blocks.AIR.defaultBlockState()
    private val key = ContextKey<List<Frame>>(Identifier.fromNamespaceAndPath("axiombreaker", "lift_terrain"))

    private class Terrain(box: AABB, points: List<BlockPos>, blocks: Array<BlockState>) {
        // One empty sentinel cell on each side lets all six neighbour reads
        // use constant strides. Ordinals are one-based. Zero is empty.
        private val x0 = box.minX.roundToInt() - 1
        private val y0 = box.minY.roundToInt() - 1
        private val z0 = box.minZ.roundToInt() - 1
        private val sx = box.maxX.roundToInt() - x0 + 1
        private val sy = box.maxY.roundToInt() - y0 + 1
        private val sz = box.maxZ.roundToInt() - z0 + 1
        private val strideY = sx * sz
        private val states = arrayOfNulls<BlockState>(strideY * sy)
        // Zero is an opening, one is opaque, two is water, three is lava. Interior
        // tests only need these bytes, even for a 32³ block selection.
        private val cover = ByteArray(states.size)
        private val ordinal = IntArray(states.size)
        private val order = IntArray(blocks.size)
        private val offsets = Direction.entries.map { it.stepX + it.stepY * strideY + it.stepZ * sx }.toIntArray()
        val sections = Long2ObjectLinkedOpenHashMap<Section>()
        var consumed = 0
            private set

        init {
            for (i in points.indices) {
                val p = points[i]
                val index = index(p.x, p.y, p.z)
                states[index] = blocks[i]
                cover[index] = when {
                    blocks[i].isSolidRender -> 1
                    Grasp.hasWater(blocks[i]) -> 2
                    !blocks[i].fluidState.isEmpty -> 3
                    else -> 0
                }
                ordinal[index] = i + 1
                order[i] = index
            }
            for (index in order) update(index)
        }

        private fun index(x: Int, y: Int, z: Int) =
            (x - x0) + (z - z0) * sx + (y - y0) * strideY

        fun position(index: Int): BlockPos =
            BlockPos(x0 + index % sx, y0 + index / strideY, z0 + index / sx % sz)

        fun state(index: Int, prefix: Int): BlockState =
            if (ordinal[index] > prefix) states[index] ?: air else air

        fun state(x: Int, y: Int, z: Int, prefix: Int): BlockState {
            if (x !in x0 until x0 + sx || y !in y0 until y0 + sy || z !in z0 until z0 + sz) return air
            return state(index(x, y, z), prefix)
        }

        private fun exposed(index: Int): Boolean {
            val block = states[index] ?: return false
            if (block.renderShape == RenderShape.MODEL && !block.isSolidRender) return true
            if (cover[index].toInt() == 0) return false
            if (block.isSolidRender) {
                for (offset in offsets) if (cover[index + offset].toInt() != 1) return true
            } else for (offset in offsets) {
                val near = cover[index + offset]
                if (near.toInt() != 1 && near != cover[index]) return true
            }
            return false
        }

        private fun update(index: Int) {
            // Consuming cells can only expose more of the surviving shell.
            // Never allocate entries or positions for an enclosed voxel.
            if (!exposed(index)) return
            val p = position(index)
            val section = sections.getOrPut(SectionPos.asLong(p)) {
                Section(BlockPos(p.x and -16, p.y and -16, p.z and -16))
            }
            section.surface.add(index)
            section.mesh = null
        }

        fun consume(from: Int, to: Int) {
            require(from == consumed && to in from..order.size)
            consumed = to
            for (i in from until to) cover[order[i]] = 0
            for (i in from until to) {
                val index = order[i]
                val p = position(index)
                sections.get(SectionPos.asLong(p))?.surface?.remove(index)
                for (offset in offsets) {
                    val near = index + offset
                    if (ordinal[near] > consumed) update(near)
                }
                // Fluid heights and model ambient occlusion can sample diagonal
                // neighbours. Invalidate adjacent section meshes at seams too.
                for (x in ((p.x - 1) shr 4)..((p.x + 1) shr 4))
                    for (y in ((p.y - 1) shr 4)..((p.y + 1) shr 4))
                        for (z in ((p.z - 1) shr 4)..((p.z + 1) shr 4))
                            sections.get(SectionPos.asLong(x, y, z))?.mesh = null
            }
        }
    }

    private class Lift(
        val level: ClientLevel,
        val terrain: Terrain,
        val height: () -> Double
    )

    private class LiftBlock(
        private val terrain: Terrain,
        private val prefix: Int,
    ) : MovingBlockRenderState() {
        override fun getBrightness(layer: LightLayer, pos: BlockPos): Int {
            val value = lightEngine.getLayerListener(layer).getLightValue(pos)
            return if (layer == LightLayer.BLOCK) maxOf(value, 11) else value
        }

        override fun getBlockState(pos: BlockPos): BlockState =
            terrain.state(pos.x, pos.y, pos.z, prefix)
    }

    /** Packed, immutable cached geometry. Coordinates are section local;
     * the camera-relative translation is the only per-frame transform. */
    private class Vertices : VertexConsumer {
        private val values = IntArrayList()
        private var size = 0
        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer {
            size = values.size
            values.add(x.toRawBits()); values.add(y.toRawBits()); values.add(z.toRawBits())
            repeat(8) { values.add(0) }
            return this
        }
        override fun setColor(r: Int, g: Int, b: Int, a: Int) =
            setColor((a shl 24) or (r shl 16) or (g shl 8) or b)
        override fun setColor(color: Int): VertexConsumer { values.set(size + 3, color); return this }
        override fun setUv(u: Float, v: Float): VertexConsumer {
            values.set(size + 4, u.toRawBits()); values.set(size + 5, v.toRawBits()); return this
        }
        override fun setUv1(u: Int, v: Int): VertexConsumer {
            values.set(size + 6, u or (v shl 16)); return this
        }
        override fun setUv2(u: Int, v: Int): VertexConsumer {
            values.set(size + 7, u or (v shl 16)); return this
        }
        override fun setUv3(u: Float, v: Float): VertexConsumer = this
        override fun setNormal(x: Float, y: Float, z: Float): VertexConsumer {
            values.set(size + 8, x.toRawBits()); values.set(size + 9, y.toRawBits())
            values.set(size + 10, z.toRawBits()); return this
        }
        override fun setLineWidth(width: Float): VertexConsumer = this
        override fun addVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float,
                               overlayCoords: Int, lightCoords: Int, nx: Float, ny: Float, nz: Float) {
            values.add(x.toRawBits()); values.add(y.toRawBits()); values.add(z.toRawBits())
            values.add(color); values.add(u.toRawBits()); values.add(v.toRawBits())
            values.add(overlayCoords); values.add(lightCoords)
            values.add(nx.toRawBits()); values.add(ny.toRawBits()); values.add(nz.toRawBits())
        }
        fun packed() = values.toIntArray()
    }

    private class Section(val origin: BlockPos) {
        val surface = IntOpenHashSet()
        var mesh: List<Mesh>? = null
    }
    internal class Mesh(val layer: ChunkSectionLayer, val vertices: IntArray) {
        fun submit(pose: PoseStack.Pose, buffer: VertexConsumer, rotate: Boolean = false) {
            var i = 0
            val matrix = pose.pose()
            val vector = org.joml.Vector3f()
            val normal = org.joml.Vector3f()
            while (i < vertices.size) {
                matrix.transformPosition(Float.fromBits(vertices[i]), Float.fromBits(vertices[i + 1]),
                    Float.fromBits(vertices[i + 2]), vector)
                normal.set(Float.fromBits(vertices[i + 8]), Float.fromBits(vertices[i + 9]), Float.fromBits(vertices[i + 10]))
                if (rotate) pose.transformNormal(normal, normal)
                buffer.addVertex(vector.x, vector.y, vector.z, vertices[i + 3],
                    Float.fromBits(vertices[i + 4]), Float.fromBits(vertices[i + 5]),
                    vertices[i + 6], vertices[i + 7], normal.x(), normal.y(), normal.z())
                i += 11
            }
        }
    }
    private class Frame(val height: Double, val origin: BlockPos, val meshes: List<Mesh>)

    /** Each detached surface can also be prepared a few cells at a time
     * while the caster is looking at it. All sampling stays on the client. */
    private class SurfaceBuilder(private val level: ClientLevel, private val terrain: Terrain, section: Section) {
        private val mc = Minecraft.getInstance()
        private val manager = mc.modelManager
        private val renderer = ModelBlockRenderer(mc.options.ambientOcclusion().get(), true, mc.blockColors)
        private val fluids = FluidRenderer(manager.fluidStateModelSet)
        private val layers = ChunkSectionLayer.entries.associateWith { Vertices() }
        private val block = LiftBlock(terrain, terrain.consumed).apply {
            cardinalLighting = level.cardinalLighting()
            lightEngine = level.lightEngine
        }
        private val iterator = section.surface.iterator()
        val done get() = !iterator.hasNext()

        fun next() {
            val index = iterator.nextInt()
            val pos = terrain.position(index)
            val state = terrain.state(index, terrain.consumed)
            block.blockPos = pos
            block.randomSeedPos = pos
            block.blockState = state
            block.biome = level.getBiome(pos)
            if (state.renderShape == RenderShape.MODEL) {
                val opaque = ModelBlockRenderer.forceOpaque(mc.options.cutoutLeaves().get(), state)
                renderer.tesselateBlock({ x, y, z, quad, instance ->
                    val layer = if (opaque) ChunkSectionLayer.SOLID else quad.materialInfo().layer()
                    layers.getValue(layer).putBlockBakedQuad(x, y, z, quad, instance)
                }, (pos.x and 15).toFloat(), (pos.y and 15).toFloat(), (pos.z and 15).toFloat(),
                    block, pos, state, manager.blockStateModelSet.get(state), state.getSeed(pos))
            }
            if (!state.fluidState.isEmpty)
                fluids.tesselate(block, pos, { layers.getValue(it) }, state, state.fluidState)
        }
        fun finish() = layers.mapNotNull { (layer, buffer) ->
            buffer.packed().takeIf { it.isNotEmpty() }?.let { Mesh(layer, it) }
        }
    }

    private fun mesh(level: ClientLevel, terrain: Terrain, section: Section): List<Mesh> {
        val builder = SurfaceBuilder(level, terrain, section)
        while (!builder.done) builder.next()
        return builder.finish()
    }

    // A detached fragment keeps the same baked texture, biome tint, random
    // seed and fluid model as the corresponding island cell.
    internal fun fragment(level: ClientLevel, pos: BlockPos, state: BlockState): List<Mesh> {
        val mc = Minecraft.getInstance()
        val manager = mc.modelManager
        val renderer = ModelBlockRenderer(mc.options.ambientOcclusion().get(), false, mc.blockColors)
        val layers = ChunkSectionLayer.entries.associateWith { Vertices() }
        val block = object : MovingBlockRenderState() {
            override fun getBrightness(layer: LightLayer, pos: BlockPos) = 15
        }.apply {
            blockPos = pos
            randomSeedPos = pos
            blockState = state
            biome = level.getBiome(pos)
            cardinalLighting = level.cardinalLighting()
            lightEngine = level.lightEngine
        }
        if (state.renderShape == RenderShape.MODEL) {
            val opaque = ModelBlockRenderer.forceOpaque(mc.options.cutoutLeaves().get(), state)
            renderer.tesselateBlock({ x, y, z, quad, instance ->
                val layer = if (opaque) ChunkSectionLayer.SOLID else quad.materialInfo().layer()
                layers.getValue(layer).putBlockBakedQuad(x, y, z, quad, instance)
            }, -.5f, -.5f, -.5f, block, pos, state, manager.blockStateModelSet.get(state), state.getSeed(pos))
        }
        if (!state.fluidState.isEmpty) {
            val fluid = FluidRenderer(manager.fluidStateModelSet)
            fluid.tesselate(block, pos, { layer ->
                val target = layers.getValue(layer)
                object : VertexConsumer by target {
                    override fun addVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float,
                                           overlayCoords: Int, lightCoords: Int, nx: Float, ny: Float, nz: Float) {
                        target.addVertex(x - (pos.x and 15) - .5f, y - (pos.y and 15) - .5f,
                            z - (pos.z and 15) - .5f, color, u, v, overlayCoords, lightCoords, nx, ny, nz)
                    }
                }
            }, state, state.fluidState)
        }
        return layers.mapNotNull { (layer, buffer) ->
            buffer.packed().takeIf { it.isNotEmpty() }?.let { Mesh(layer, it) }
        }
    }

    private val lifts = LinkedHashMap<Long, Lift>()

    private class Preview(val level: ClientLevel, val anchor: BlockPos, val radius: Int) {
        private val mc = Minecraft.getInstance()
        private val models = mc.modelManager.blockStateModelSet
        private val fluids = mc.modelManager.fluidStateModelSet
        private val smooth = mc.options.ambientOcclusion().get()
        private val leaves = mc.options.cutoutLeaves().get()
        private val edge = Grasp.edge(radius)
        private val born = level.gameTime
        var aimed = born
        private var column = 0
        private var cap = 0
        private var findingCap = true
        private var failed = false
        private val points = ArrayList<BlockPos>()
        private val states = ArrayList<BlockState>()
        val mask = RiftProjection.LiftMask()
        private var terrain: Terrain? = null
        private var remaining = ArrayDeque<Section>()
        private var builder: SurfaceBuilder? = null

        // Keep a completed preview as long as the player keeps aiming at
        // the same cell. Recheck every state at pickup regardless of age.
        fun current() = level.gameTime - aimed <= 10 && (terrain != null || level.gameTime - born <= 80) &&
            mc.level === level && mc.modelManager.blockStateModelSet === models &&
            mc.modelManager.fluidStateModelSet === fluids && smooth == mc.options.ambientOcclusion().get() &&
            leaves == mc.options.cutoutLeaves().get()

        private fun sampleColumn() {
            val x = anchor.x + column / edge - radius
            val z = anchor.z + column % edge - radius
            val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4)
            if (chunk == null) {
                failed = true
                return
            }
            if (findingCap) {
                for (y in minOf(Grasp.ABOVE, edge - 1) downTo cap + 1) {
                    val pos = BlockPos(x, anchor.y + y, z)
                    if (level.isInsideBuildHeight(pos) && !chunk.getBlockState(pos).isAir) {
                        cap = y
                        break
                    }
                }
            } else {
                for (y in cap + 1 - edge..cap) {
                    val pos = BlockPos(x, anchor.y + y, z)
                    if (!level.isInsideBuildHeight(pos)) continue
                    val state = chunk.getBlockState(pos)
                    val fluid = Grasp.hasLiftableFluid(state)
                    if (state.isAir || state.getDestroySpeed(level, pos) < 0f ||
                        state.block is LiquidBlock && !fluid) continue
                    if (state.hasBlockEntity() || !fluid &&
                        (state.renderShape != RenderShape.MODEL || !state.fluidState.isEmpty)) {
                        failed = true
                        return
                    }
                    points.add(pos)
                    states.add(state)
                    mask.add(pos, state)
                }
            }
            column++
            if (column == edge * edge && findingCap) {
                column = 0
                findingCap = false
            }
        }

        fun prepare(camera: Vec3, deadline: Long) {
            if (failed || !current() || level.gameTime - born < 2) return
            while (column < edge * edge && System.nanoTime() < deadline && !failed) sampleColumn()
            if (failed || column < edge * edge || points.isEmpty() || System.nanoTime() >= deadline) return
            val image = terrain ?: run {
                val low = anchor.offset(-radius, cap + 1 - edge, -radius)
                val high = low.offset(edge - 1, edge - 1, edge - 1)
                val volume = Terrain(AABB.encapsulatingFullBlocks(low, high), points, states.toTypedArray())
                terrain = volume
                remaining = ArrayDeque(volume.sections.values.sortedBy { it.origin.distToCenterSqr(camera) })
                volume
            }
            while (remaining.isNotEmpty() && System.nanoTime() < deadline) {
                val section = remaining.first()
                val work = builder ?: SurfaceBuilder(level, image, section).also { builder = it }
                while (!work.done && System.nanoTime() < deadline) work.next()
                if (!work.done) return
                section.mesh = work.finish()
                remaining.removeFirst()
                builder = null
            }
        }

        /** The actual server's exact ordered selection and fresh block
         * snapshot always win. A prediction cannot supply missing cells. */
        fun take(actual: List<BlockPos>, blocks: Array<BlockState>): Terrain? {
            val image = terrain ?: return null
            if (!current() || actual.size != points.size || blocks.size != states.size) return null
            for (i in actual.indices) {
                if (actual[i] != points[i] || blocks[i] !== states[i]) return null
            }
            return image
        }
    }

    private var preview: Preview? = null

    fun aim(level: ClientLevel, anchor: BlockPos?, radius: Int) {
        if (anchor == null || radius < 8 || lifts.isNotEmpty()) {
            preview = null
            return
        }
        val old = preview
        if (old != null && old.anchor == anchor && old.radius == radius && old.level === level && old.current())
            old.aimed = level.gameTime
        else preview = Preview(level, anchor.immutable(), radius)
    }

    fun show(id: Long, level: ClientLevel, box: AABB, points: List<BlockPos>, blocks: Array<BlockState>,
             height: () -> Double): RiftProjection.LiftMask? {
        lifts.entries.removeIf { it.value.level !== level }
        val prediction = preview?.takeIf { it.level === level }
        val cached = prediction?.take(points, blocks)
        preview = null
        lifts[id] = Lift(level, cached ?: Terrain(box, points, blocks), height)
        return if (cached == null) null else prediction.mask
    }

    /** Newly consumed blocks expose only their surviving six neighbors. */
    fun consume(id: Long, from: Int, to: Int) {
        val lift = lifts[id] ?: return
        lift.terrain.consume(from, to)
    }

    fun hide(id: Long) {
        lifts.remove(id)
    }

    fun clear() {
        lifts.clear()
        preview = null
    }

    @JvmStatic @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val level = Minecraft.getInstance().level
        lifts.entries.removeIf { it.value.level !== level }
        if (preview?.current() == false) preview = null
    }

    @JvmStatic @SubscribeEvent
    fun extract(event: ExtractLevelRenderStateEvent) {
        preview?.takeIf { it.level === event.level && lifts.isEmpty() }?.prepare(
            event.renderState.cameraRenderState.pos, System.nanoTime() + 2_500_000L)
        val frames = ArrayList<Frame>()
        for (lift in lifts.values) {
            if (lift.level !== event.level) continue
            val height = lift.height()
            if (!height.isFinite() || height < 0) continue
            val terrain = lift.terrain
            for (section in terrain.sections.values) {
                if (section.surface.isEmpty()) continue
                val origin = section.origin
                if (!event.frustum.isVisible(AABB.encapsulatingFullBlocks(origin, origin.offset(15, 15, 15)).move(0.0, height, 0.0))) continue
                val meshes = section.mesh ?: mesh(event.level, terrain, section).also { section.mesh = it }
                if (meshes.isNotEmpty()) frames += Frame(height, origin, meshes)
            }
        }
        event.renderState.setRenderData(key, frames)
    }

    @JvmStatic @SubscribeEvent
    fun submit(event: SubmitCustomGeometryEvent) {
        val state = event.levelRenderState
        val frames = state.getRenderData(key) ?: return
        val camera = state.cameraRenderState.pos
        val poses = event.poseStack
        for (frame in frames) {
            poses.pushPose()
            try {
                poses.translate(frame.origin.x - camera.x, frame.origin.y + frame.height - camera.y, frame.origin.z - camera.z)
                for (mesh in frame.meshes) {
                    val type = when (mesh.layer) {
                        ChunkSectionLayer.SOLID -> RenderTypes.solidMovingBlock()
                        ChunkSectionLayer.CUTOUT -> RenderTypes.cutoutMovingBlock()
                        ChunkSectionLayer.TRANSLUCENT -> RenderTypes.translucentMovingBlock()
                    }
                    event.submitNodeCollector.submitCustomGeometry(poses, type) { pose, buffer -> mesh.submit(pose, buffer) }
                }
            } finally {
                poses.popPose()
            }
        }
    }
}
