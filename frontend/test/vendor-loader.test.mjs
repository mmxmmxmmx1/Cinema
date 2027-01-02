import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import vm from 'node:vm';
import test from 'node:test';

const loaderPath = new URL('../src/modules/vendor-loader.js', import.meta.url);

class FakeElement {
  constructor(tagName) {
    this.tagName = tagName;
    this.children = [];
    this.classes = new Set();
    this.attributes = new Map();
    this.classList = { add: (name) => this.classes.add(name) };
    this.textContent = '';
    this.src = '';
    this.defer = false;
    this.onload = null;
    this.onerror = null;
    this.innerHtmlWrites = [];
  }

  append(...children) {
    this.children.push(...children);
  }

  setAttribute(name, value) {
    this.attributes.set(name, String(value));
  }

  replaceChildren(...children) {
    this.children = [...children];
  }

  set innerHTML(value) {
    this.innerHtmlWrites.push(value);
  }
}

test('boot errors keep runtime details in the console and off the page', async () => {
  const source = await readFile(loaderPath, 'utf8');
  const root = new FakeElement('div');
  const listeners = new Map();
  const diagnostics = [];
  const document = {
    getElementById(id) {
      return id === 'root' ? root : null;
    },
    querySelectorAll() {
      return [];
    },
    createElement(tagName) {
      return new FakeElement(tagName);
    },
    head: {
      appendChild(script) {
        queueMicrotask(() => script.onload());
      }
    }
  };
  const window = {
    Vue: {},
    addEventListener(type, listener) {
      listeners.set(type, listener);
    },
    dispatchEvent() {
    }
  };
  const context = {
    window,
    document,
    console: { error: (...args) => diagnostics.push(args.join(' ')) },
    Event: class Event {
      constructor(type) {
        this.type = type;
      }
    },
    CustomEvent: class CustomEvent {
      constructor(type, init) {
        this.type = type;
        this.detail = init && init.detail;
      }
    },
    Promise,
    JSON,
    String,
    Array,
    Error,
    queueMicrotask
  };

  vm.runInNewContext(source, context, { filename: 'vendor-loader.js' });
  listeners.get('error')({ message: '<img src=x onerror=alert(1)>' });
  await new Promise((resolve) => setImmediate(resolve));

  assert.equal(root.innerHtmlWrites.length, 0);
  assert.equal(root.children.length, 1);
  const panel = root.children[0];
  assert.equal(panel.children.length, 2);
  assert.equal(panel.children[0].textContent, '前端載入失敗');
  assert.equal(panel.children[1].textContent, '請重新整理頁面後再試。');
  assert.match(diagnostics.join('\n'), /<img src=x onerror=alert\(1\)>/);
  assert.doesNotMatch(source, /\.innerHTML\s*=/);
});
