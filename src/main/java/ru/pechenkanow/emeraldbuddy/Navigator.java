package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Поиск пути для питомца (A* по блокам).
 * Питомец маленький (0.4 × 0.45), запрыгивает на 1 блок, спускается до 3 блоков,
 * обходит воду и лаву (сам плавать не умеет) и старается не идти по самому краю лужи.
 * Если до цели не дойти (игрок в воде, в воздухе, за стеной) — идёт к ближайшей достижимой точке.
 */
public final class Navigator {
	private static final int MAX_NODES = 2500;
	private static final int MAX_DROP = 3;

	private record Node(BlockPos pos, double g, double f, Node parent) {}

	private Navigator() {}

	/**
	 * @return точки пути (центры блоков на уровне «пола»), без стартовой; пустой список — пути нет.
	 */
	public static List<Vec3> find(ClientLevel lvl, Vec3 from, Vec3 to, int range) {
		BlockPos start = standable(lvl, BlockPos.containing(from.x, from.y + 0.1, from.z));
		if (start == null) return List.of();
		BlockPos goal = BlockPos.containing(to.x, to.y + 0.1, to.z);
		BlockPos goalStand = standable(lvl, goal);
		if (goalStand != null) goal = goalStand;

		PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
		Map<BlockPos, Double> best = new HashMap<>();
		Set<BlockPos> closed = new HashSet<>();
		Node first = new Node(start, 0, h(start, goal), null);
		open.add(first);
		best.put(start, 0.0);
		Node closest = first;
		double closestH = h(start, goal);
		int expanded = 0;

		while (!open.isEmpty() && expanded < MAX_NODES) {
			Node cur = open.poll();
			if (!closed.add(cur.pos)) continue;
			expanded++;
			double hc = h(cur.pos, goal);
			if (hc < closestH) {
				closestH = hc;
				closest = cur;
			}
			if (cur.pos.equals(goal) || (Math.abs(cur.pos.getX() - goal.getX()) + Math.abs(cur.pos.getZ() - goal.getZ()) <= 1
					&& Math.abs(cur.pos.getY() - goal.getY()) <= 1)) {
				return toPath(cur);
			}
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dz == 0) continue;
					BlockPos side = cur.pos.offset(dx, 0, dz);
					if (Math.abs(side.getX() - start.getX()) > range || Math.abs(side.getZ() - start.getZ()) > range) continue;
					// По диагонали — только если оба соседних прохода свободны (не режем углы).
					if (dx != 0 && dz != 0) {
						if (!passable(lvl, cur.pos.offset(dx, 0, 0)) || !passable(lvl, cur.pos.offset(0, 0, dz))) continue;
					}
					BlockPos next = step(lvl, cur.pos, side);
					if (next == null || closed.contains(next)) continue;
					double cost = (dx != 0 && dz != 0) ? 1.414 : 1.0;
					int dy = next.getY() - cur.pos.getY();
					if (dy > 0) cost += 0.6;          // прыжок
					if (dy < 0) cost += 0.25 * -dy;   // спуск
					cost += danger(lvl, next);        // край лужи/лавы
					if (PetPhysics.isDoor(lvl.getBlockState(next))) cost += 0.3; // двери видит и проходит
					double g = cur.g + cost;
					Double old = best.get(next);
					if (old != null && old <= g) continue;
					best.put(next, g);
					open.add(new Node(next, g, g + h(next, goal), cur));
				}
			}
		}
		// Цель недостижима — идём как можно ближе.
		return closest == first ? List.of() : toPath(closest);
	}

	private static double h(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ(), dy = a.getY() - b.getY();
		return Math.sqrt(dx * dx + dz * dz) + Math.abs(dy) * 0.5;
	}

	private static List<Vec3> toPath(Node n) {
		List<Vec3> out = new ArrayList<>();
		while (n != null && n.parent != null) {
			out.add(new Vec3(n.pos.getX() + 0.5, n.pos.getY(), n.pos.getZ() + 0.5));
			n = n.parent;
		}
		Collections.reverse(out);
		return out;
	}

	/** Куда попадём, шагнув из from в соседнюю колонку side: тот же уровень, на блок выше или ниже. */
	private static BlockPos step(ClientLevel lvl, BlockPos from, BlockPos side) {
		if (walkable(lvl, side)) return side;
		// Ступенька вверх: нужно место над головой в текущей клетке.
		BlockPos up = side.above();
		if (walkable(lvl, up) && passable(lvl, from.above())) return up;
		// Спуск: колонка свободна, ищем пол ниже.
		if (!passable(lvl, side)) return null;
		BlockPos down = side.below();
		for (int i = 0; i < MAX_DROP; i++) {
			if (hasFluid(lvl, down)) return null;
			if (walkable(lvl, down)) return down;
			if (!passable(lvl, down)) return null;
			down = down.below();
		}
		return null;
	}

	/** На этой клетке можно стоять: она свободна, под ней твёрдо, и нет жидкости. */
	public static boolean walkable(ClientLevel lvl, BlockPos p) {
		if (!passable(lvl, p) || hasFluid(lvl, p)) return false;
		BlockPos below = p.below();
		BlockState s = lvl.getBlockState(below);
		if (s.getCollisionShape(lvl, below).isEmpty()) return false;
		if (!s.getFluidState().isEmpty()) return false;
		String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
		// Не наступаем на опасное.
		return !(id.equals("magma_block") || id.equals("campfire") || id.equals("soul_campfire") || id.contains("cactus")
				|| id.equals("sweet_berry_bush") || id.equals("powder_snow") || id.contains("pointed_dripstone"));
	}

	/** Питомец помещается в клетке (хитбокс 0.4 × 0.45 у пола). */
	public static boolean passable(ClientLevel lvl, BlockPos p) {
		double x = p.getX() + 0.5, y = p.getY() + 0.01, z = p.getZ() + 0.5;
		AABB box = new AABB(x - EmeraldPet.R, y, z - EmeraldPet.R, x + EmeraldPet.R, y + EmeraldPet.H, z + EmeraldPet.R);
		if (!PetPhysics.free(lvl, box)) return false;
		BlockState s = lvl.getBlockState(p);
		String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
		return !(id.equals("fire") || id.equals("soul_fire") || id.contains("cobweb") || id.contains("sweet_berry"));
	}

	private static boolean hasFluid(ClientLevel lvl, BlockPos p) {
		return !lvl.getFluidState(p).isEmpty();
	}

	/** Штраф за соседство с водой/лавой — чтобы обходить лужи с запасом. */
	private static double danger(ClientLevel lvl, BlockPos p) {
		double cost = 0;
		for (Direction d : Direction.Plane.HORIZONTAL) {
			FluidState f = lvl.getFluidState(p.relative(d));
			FluidState fb = lvl.getFluidState(p.relative(d).below());
			if (f.is(FluidTags.LAVA) || fb.is(FluidTags.LAVA)) cost += 4;
			else if (!f.isEmpty() || !fb.isEmpty()) cost += 1.2;
		}
		return cost;
	}

	/** Ближайшая клетка, где можно стоять (ищем вниз и вверх на пару блоков). */
	public static BlockPos standable(ClientLevel lvl, BlockPos p) {
		if (walkable(lvl, p)) return p;
		for (int i = 1; i <= 3; i++) {
			if (walkable(lvl, p.below(i))) return p.below(i);
			if (walkable(lvl, p.above(i))) return p.above(i);
		}
		return null;
	}

	/** Ближайшее свободное место рядом — чтобы выбраться, если оказался внутри блока. */
	public static Vec3 escape(ClientLevel lvl, Vec3 from) {
		BlockPos base = BlockPos.containing(from);
		Vec3 bestPos = null;
		double bestD = Double.MAX_VALUE;
		for (int r = 0; r <= 3 && bestPos == null; r++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dy = -1; dy <= r + 1; dy++) {
					for (int dz = -r; dz <= r; dz++) {
						BlockPos p = base.offset(dx, dy, dz);
						if (!walkable(lvl, p)) continue;
						Vec3 v = new Vec3(p.getX() + 0.5, p.getY() + 0.01, p.getZ() + 0.5);
						double d = v.distanceToSqr(from);
						if (d < bestD) {
							bestD = d;
							bestPos = v;
						}
					}
				}
			}
		}
		return bestPos;
	}
}
