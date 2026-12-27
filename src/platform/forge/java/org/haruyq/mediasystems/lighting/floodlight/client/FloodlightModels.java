package org.haruyq.mediasystems.lighting.floodlight.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import net.minecraftforge.client.model.data.ModelData;

public final class FloodlightModels {
    private FloodlightModels() {
    }

    public static List<BakedQuad> quads(BakedModel model, Level level, BlockPos pos, BlockState state,
                                        Direction side, RandomSource random) {
        ModelData raw = level.getModelDataManager().getAt(pos);
        ModelData data = model.getModelData(level, pos, state, raw == null ? ModelData.EMPTY : raw);
        List<BakedQuad> result = new ArrayList<>();
        for (var layer : model.getRenderTypes(state, random, data)) {
            random.setSeed(state.getSeed(pos));
            result.addAll(model.getQuads(state, side, random, data, layer));
        }
        return result;
    }

    public static BakedQuad quad(int[] vertices, BakedQuad source) {
        return new BakedQuad(vertices, source.getTintIndex(), source.getDirection(), source.getSprite(),
                source.isShade(), source.hasAmbientOcclusion());
    }

    public static int pixel(TextureAtlasSprite sprite, int frame, int x, int y) {
        return sprite.getPixelRGBA(frame, x, y);
    }
}
