/**
 * @format
 */

import React from 'react';
import ReactTestRenderer from 'react-test-renderer';
import App from '../App';
import AdBlocker from '../specs/NativeAdBlocker';

// Gives SafeAreaProvider fixed screen measurements so it renders in tests.
jest.mock('react-native-safe-area-context', () =>
  require('react-native-safe-area-context/jest/mock').default,
);

// The Kotlin module doesn't exist in Jest, so replace it with a fake.
jest.mock('../specs/NativeAdBlocker', () => ({
  __esModule: true,
  default: {
    start: jest.fn(() => Promise.resolve(true)),
    stop: jest.fn(),
    isRunning: jest.fn(() => false),
  },
}));

function textOf(renderer: ReactTestRenderer.ReactTestRenderer) {
  return JSON.stringify(renderer.toJSON());
}

test('turns blocking on and off', async () => {
  let renderer!: ReactTestRenderer.ReactTestRenderer;
  await ReactTestRenderer.act(() => {
    renderer = ReactTestRenderer.create(<App />);
  });
  expect(textOf(renderer)).toContain('OFF');

  const button = renderer.root.findByProps({ accessibilityLabel: 'Ad blocking' });

  await ReactTestRenderer.act(async () => {
    await button.props.onPress();
  });
  expect(AdBlocker.start).toHaveBeenCalled();
  expect(textOf(renderer)).toContain('Blocking ads');

  await ReactTestRenderer.act(async () => {
    await button.props.onPress();
  });
  expect(AdBlocker.stop).toHaveBeenCalled();
  expect(textOf(renderer)).toContain('Not blocking');
});
