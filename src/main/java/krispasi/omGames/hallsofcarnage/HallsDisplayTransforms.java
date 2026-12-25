package krispasi.omGames.hallsofcarnage;

import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class HallsDisplayTransforms {
    private static final Vector3f BLOCK_CENTER = new Vector3f(0.5f, 0.5f, 0.5f);

    private HallsDisplayTransforms() {
    }

    /**
     * Only sends changes. A new interpolation start without a new transformation makes the client play the last movement
     * again, every time.
     */
    static void transformSmoothly(Display display, Transformation next, int ticks) {
        Transformation current = display.getTransformation();
        if (current.getTranslation().equals(next.getTranslation(), 0.0005f)
                && current.getScale().equals(next.getScale(), 0.0005f)
                && current.getLeftRotation().equals(next.getLeftRotation(), 0.0005f)
                && current.getRightRotation().equals(next.getRightRotation(), 0.0005f)) {
            return;
        }
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(ticks);
        display.setTransformation(next);
    }

    /**
     * Where a part of a building model belongs. In the model, north (-z) is the front.
     *
     * @param base the middle of the model's bottom
     * @param facing where the front looks
     */
    static Location partLocation(Location base, HallsModelPart part, BlockFace facing) {
        Vector3f offset = facingRotation(facing).transform(
                new Vector3f((float) part.offsetX(), 0.0f, (float) part.offsetZ()));
        return base.clone().add(offset.x, part.offsetY() + part.scaleY() * 0.5, offset.z);
    }

    static Transformation partTransformation(HallsModelPart part, BlockFace facing) {
        return centeredBlock(part.scaleX(), part.scaleY(), part.scaleZ(), facingRotation(facing).mul(partRotation(part)));
    }

    /** How a part is turned in its model. */
    static Quaternionf partRotation(HallsModelPart part) {
        return new Quaternionf().rotateXYZ((float) Math.toRadians(part.rotationX()),
                (float) Math.toRadians(part.rotationY()), (float) Math.toRadians(part.rotationZ()));
    }

    /** Turns north into the given direction. Angles go counterclockwise when seen from above. */
    private static Quaternionf facingRotation(BlockFace facing) {
        return new Quaternionf().rotateY((float) Math.toRadians(switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        }));
    }

    static Transformation centeredBlock(double scaleX, double scaleY, double scaleZ) {
        return centeredBlock(scaleX, scaleY, scaleZ, new Quaternionf());
    }

    static Transformation centeredBlock(double scaleX, double scaleY, double scaleZ, Quaternionf rotation) {
        Vector3f scale = new Vector3f((float) scaleX, (float) scaleY, (float) scaleZ);
        Vector3f transformedCenter = new Vector3f(BLOCK_CENTER).mul(scale).rotate(rotation);
        return new Transformation(
                transformedCenter.negate(),
                new Quaternionf(rotation),
                scale,
                new Quaternionf());
    }

    static Transformation bottomCenteredBlock(double scaleX, double scaleY, double scaleZ) {
        return bottomCenteredBlock(scaleX, scaleY, scaleZ, new Quaternionf());
    }

    static Transformation bottomCenteredBlock(double scaleX, double scaleY, double scaleZ, Quaternionf rotation) {
        Vector3f scale = new Vector3f((float) scaleX, (float) scaleY, (float) scaleZ);
        Vector3f bottomCenter = new Vector3f(0.5f, 0.0f, 0.5f);
        Vector3f transformedBottomCenter = new Vector3f(bottomCenter).mul(scale).rotate(rotation);
        return new Transformation(
                transformedBottomCenter.negate(),
                new Quaternionf(rotation),
                scale,
                new Quaternionf());
    }
}
