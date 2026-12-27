package org.haruyq.mediasystems.lighting.floodlight.client;

import java.util.List;

import org.haruyq.mediasystems.platform.MsModels;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public final class FloodlightModels {
    private FloodlightModels() {
    }

    public static List<BakedQuad> quads(BakedModel model, Level level, BlockPos pos, BlockState state,
                                        Direction side, RandomSource random) {
        return MsModels.getQuads(model, state, side, random);
    }

    public static BakedQuad quad(int[] vertices, BakedQuad source) {
        return new BakedQuad(vertices, source.getTintIndex(), source.getDirection(), source.getSprite(), source.isShade());
    }

    public static int pixel(TextureAtlasSprite sprite, int frame, int x, int y) {
        var image = MsModels.getOriginalImage(sprite.contents());
        if (image.getWidth() == sprite.contents().width() && image.getHeight() == sprite.contents().height()) {
            return image.getPixelRGBA(x, y);
        }
        int across = image.getWidth() / sprite.contents().width();
        int px = frame % across * sprite.contents().width() + x;
        int py = frame / across * sprite.contents().height() + y;
        return image.getPixelRGBA(px, py);
    }
}
