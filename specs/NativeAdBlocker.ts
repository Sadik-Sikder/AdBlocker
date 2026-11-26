import type { TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export interface Spec extends TurboModule {
  start(): Promise<boolean>;
  stop(): void;
  isRunning(): boolean;
}

export default TurboModuleRegistry.getEnforcing<Spec>('AdBlocker');
