package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Столкновения питомца с блоками.
 * Он маленький, поэтому проскальзывает в щель под дверью и калиткой —
 * двери для него проход, а не стена (даже закрытые).
 */
public final class PetPhysics {
	private PetPhysics() {}

	public static boolean isDoor(BlockState s) {
		String id = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
		return id.endsWith("_door") || id.endsWith("_fence_gate");
	}

	/** Свободно ли место для хитбокса питомца. */
	public static boolean free(ClientLevel lvl, AABB box) {
		int x0 = (int) Math.floor(box.minX), x1 = (int) Math.floor(box.maxX - 1e-7);
		int y0 = (int) Math.floor(box.minY) - 1, y1 = (int) Math.floor(box.maxY - 1e-7);
		int z0 = (int) Math.floor(box.minZ), z1 = (int) Math.floor(box.maxZ - 1e-7);
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int x = x0; x <= x1; x++) {
			for (int y = y0; y <= y1; y++) {
				for (int z = z0; z <= z1; z++) {
					m.set(x, y, z);
					BlockState s = lvl.getBlockState(m);
					if (s.isAir() || isDoor(s)) continue;
					VoxelShape shape = s.getCollisionShape(lvl, m);
					if (shape.isEmpty()) continue;
					for (AABB part : shape.toAabbs()) {
						if (part.move(x, y, z).intersects(box)) return false;
					}
				}
			}
		}
		return true;
	}
}
