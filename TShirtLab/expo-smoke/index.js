import React, { useEffect, useState } from 'react';
import { Text, View } from 'react-native';
import { registerRootComponent } from 'expo';
import { requireNativeModule } from 'expo-modules-core';

function App() {
  const [status, setStatus] = useState('Checking garment bridge…');
  useEffect(() => {
    async function smoke() {
      let native;
      let id;
      try {
        native = requireNativeModule('GarmentSmoke');
        const uri = await native.fixtureUri();
        const garment = await native.extractFlat(uri, [
          { x: 0.5, y: 0.5, positive: true },
          { x: 0.02, y: 0.02, positive: false },
        ]);
        id = garment.id;
        const first = await native.preview(id, 'm_regular', true);
        const second = await native.preview(id, 'f_regular', true);
        if (first.status !== 'preview' || second.status !== 'preview' ||
            first.coverage < 0.99 || second.coverage < 0.99 ||
            first.imageUri === second.imageUri || !(await native.release(id))) {
          throw new Error('Expected two distinct local previews and successful release');
        }
        id = undefined;
        native.reportSmoke(true);
        setStatus('Flat garment, two mannequins: passed');
      } catch (error) {
        if (id) await native.release(id).catch(() => {});
        native?.reportSmoke(false);
        console.error('EXPO_GARMENT_BRIDGE_FAILED', String(error));
        setStatus('Garment bridge failed');
      }
    }
    void smoke();
  }, []);
  return <View style={{ flex: 1, justifyContent: 'center', padding: 28 }}><Text>{status}</Text></View>;
}

registerRootComponent(App);
