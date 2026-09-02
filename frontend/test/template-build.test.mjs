import assert from 'node:assert/strict';
import test from 'node:test';

import {
  buildArtifacts,
  compileVueTemplates,
  countTemplateProperties
} from '../scripts/build.mjs';

test('precompiles interpolation into a static render function', () => {
  const source = "const Message = { template: '<p>{{ message }}</p>', props: ['message'] };";
  const output = compileVueTemplates(source, 'message.js');

  assert.equal(countTemplateProperties(source), 1);
  assert.equal(countTemplateProperties(output), 0);
  assert.match(output, /render:\s*\(function \(Vue\)/);
  assert.match(output, /function render\(_ctx, _cache\)/);
  assert.doesNotMatch(output, /new Function\s*\(/);
});

test('precompiles Vue directives and component resolution', () => {
  const source = `
    const Panel = {
      template: \`<section v-if="visible"><router-link :to="target">{{ label }}</router-link></section>\`
    };
  `;
  const output = compileVueTemplates(source, 'panel.js');

  assert.equal(countTemplateProperties(output), 0);
  assert.match(output, /resolveComponent/);
  assert.match(output, /_ctx\.visible/);
});

test('all generated SPA artifacts are runtime-compiler free', async () => {
  const artifacts = await buildArtifacts();
  const spaArtifacts = artifacts.filter((artifact) => artifact.output.endsWith('/app.js')
    || artifact.output.endsWith('/spa-shared.js')
    || artifact.output.endsWith('/app-pages.js'));
  const runtimeArtifacts = artifacts.filter((artifact) => artifact.output.includes('/vue.runtime.global'));

  assert.equal(spaArtifacts.length, 3);
  assert.equal(runtimeArtifacts.length, 2);
  for (const artifact of spaArtifacts) {
    assert.equal(countTemplateProperties(artifact.content, artifact.output), 0);
    assert.doesNotMatch(artifact.content, /new Function\s*\(/);
  }
  for (const artifact of runtimeArtifacts) {
    assert.doesNotMatch(artifact.content, /new Function\s*\(/);
  }
});
