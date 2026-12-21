// 26.3 PotDecorations.STREAM_CODEC writes four optional item templates, including
// on the decorated-pot advancement icon. The pinned data describes a varint list.
const customPackets = {
  '26.3': {
    types: {
      PotDecorations26: ['container', ['back', 'left', 'right', 'front'].map(name =>
        ({ name, type: ['option', 'ItemStackTemplate'] }))],
      SlotComponent: ['container', [{}, { type: ['switch', {
        fields: { pot_decorations: 'PotDecorations26' },
      }] }]],
    },
  },
};

module.exports = { customPackets };
