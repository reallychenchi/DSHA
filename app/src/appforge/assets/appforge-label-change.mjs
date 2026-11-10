export const labelChange = Object.freeze({
  resource: 'android:label', before: 'AppForge Ad Fixture', after: 'AppForge Renamed Fixture',
});

export function updateLabel(xml) {
  const applications = [...xml.matchAll(/<application\b[^>]*>/g)];
  if (applications.length !== 1) return null;
  const [application] = applications[0];
  const labels = [...application.matchAll(/\sandroid:label="([^"]*)"/g)];
  if (labels.length !== 1 || labels[0][1] !== labelChange.before) return null;
  const updated = application.replace(`android:label="${labelChange.before}"`, `android:label="${labelChange.after}"`);
  const start = applications[0].index;
  return xml.slice(0, start) + updated + xml.slice(start + application.length);
}
