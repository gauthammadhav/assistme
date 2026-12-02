import React, { useEffect, useRef } from 'react';
import { Animated, StyleSheet, View } from 'react-native';

interface GlyphProps {
  size?: number;
  color?: string;
}

export function MicGlyph({ size = 48, color = '#FFFFFF' }: GlyphProps) {
  const stroke = Math.max(2, Math.round(size * 0.085));
  const headWidth = Math.round(size * 0.36);
  const headHeight = Math.round(size * 0.54);
  const cupWidth = Math.round(size * 0.6);
  const cupHeight = Math.round(size * 0.34);
  const stemHeight = Math.round(size * 0.14);
  const baseWidth = Math.round(size * 0.38);

  return (
    <View
      style={{
        width: size,
        height: size,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      {/* Mic capsule */}
      <View
        style={{
          width: headWidth,
          height: headHeight,
          borderRadius: headWidth / 2,
          backgroundColor: color,
          marginBottom: -Math.round(cupHeight * 0.42),
          zIndex: 2,
        }}
      />
      {/* U-shaped cradle */}
      <View
        style={{
          width: cupWidth,
          height: cupHeight,
          borderBottomLeftRadius: cupWidth / 2,
          borderBottomRightRadius: cupWidth / 2,
          borderLeftWidth: stroke,
          borderRightWidth: stroke,
          borderBottomWidth: stroke,
          borderColor: color,
        }}
      />
      {/* Stand stem */}
      <View
        style={{
          width: stroke,
          height: stemHeight,
          backgroundColor: color,
        }}
      />
      {/* Base */}
      <View
        style={{
          width: baseWidth,
          height: stroke,
          borderRadius: stroke / 2,
          backgroundColor: color,
        }}
      />
    </View>
  );
}

interface WaveformGlyphProps {
  color?: string;
  barWidth?: number;
  maxHeight?: number;
  gap?: number;
  animated?: boolean;
}

const BAR_RATIOS = [0.32, 0.56, 0.82, 1.0, 0.72, 0.48, 0.32];

export function WaveformGlyph({
  color = '#FFFFFF',
  barWidth = 3,
  maxHeight = 20,
  gap = 3,
  animated = false,
}: WaveformGlyphProps) {
  const anim = useRef(new Animated.Value(0)).current;

  useEffect(() => {
    if (!animated) {
      anim.stopAnimation();
      anim.setValue(0);
      return;
    }

    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(anim, {
          toValue: 1,
          duration: 420,
          useNativeDriver: true,
        }),
        Animated.timing(anim, {
          toValue: 0,
          duration: 420,
          useNativeDriver: true,
        }),
      ]),
    );
    loop.start();
    return () => loop.stop();
  }, [anim, animated]);

  return (
    <View style={[styles.waveRow, { gap, height: maxHeight }]}>
      {BAR_RATIOS.map((ratio, idx) => {
        const baseHeight = Math.max(4, Math.round(maxHeight * ratio));
        const scaleY = animated
          ? anim.interpolate({
              inputRange: [0, 1],
              outputRange: idx % 2 === 0 ? [0.75, 1.15] : [1.1, 0.7],
            })
          : 1;

        return (
          <Animated.View
            key={idx}
            style={{
              width: barWidth,
              height: baseHeight,
              borderRadius: barWidth / 2,
              backgroundColor: color,
              transform: [{ scaleY }],
            }}
          />
        );
      })}
    </View>
  );
}

export function StopCircleGlyph({ size = 18, color = '#FFFFFF' }: GlyphProps) {
  const border = Math.max(1.8, Math.round(size * 0.11));
  const inner = Math.max(5, Math.round(size * 0.34));

  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        borderWidth: border,
        borderColor: color,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <View
        style={{
          width: inner,
          height: inner,
          borderRadius: 1.5,
          backgroundColor: color,
        }}
      />
    </View>
  );
}

export function SlidersGlyph({ size = 20, color = '#0B224E' }: GlyphProps) {
  const lineHeight = 2;
  const knobSize = Math.max(5, Math.round(size * 0.28));

  return (
    <View style={{ width: size, height: size, justifyContent: 'space-between', paddingVertical: 2 }}>
      {[0.25, 0.72, 0.42].map((pos, idx) => (
        <View key={idx} style={{ justifyContent: 'center', height: knobSize }}>
          <View
            style={{
              height: lineHeight,
              width: size,
              borderRadius: lineHeight / 2,
              backgroundColor: color,
            }}
          />
          <View
            style={{
              position: 'absolute',
              left: Math.round((size - knobSize) * pos),
              width: knobSize,
              height: knobSize,
              borderRadius: knobSize / 2,
              backgroundColor: '#FFFFFF',
              borderWidth: 2,
              borderColor: color,
            }}
          />
        </View>
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  waveRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
  },
});
