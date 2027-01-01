/**
 * Minecraft block library for Forkbench.
 * Lets users search and place any Minecraft block (with textures and shape) into the project.
 */
import { Texture } from './texturing/textures.js';
import { Cube } from './outliner/types/cube.js';
import { Group } from './outliner/types/group.js';

const LIBRARY_URL = 'assets/minecraft/blocks.json';
const TEXTURE_BASE = 'assets/minecraft/blocks/';

let libraryPromise = null;
let libraryBlocks = [];

function syncDataURL(url) {
	const xhr = new XMLHttpRequest();
	xhr.open('GET', url, false);
	xhr.overrideMimeType('text/plain; charset=x-user-defined');
	xhr.send(null);
	if (xhr.status !== 200 && xhr.status !== 0) {
		throw new Error('Cannot load ' + url + ' (' + xhr.status + ')');
	}
	let binary = '';
	const response = xhr.responseText;
	for (let i = 0; i < response.length; i++) {
		binary += String.fromCharCode(response.charCodeAt(i) & 0xff);
	}
	return 'data:image/png;base64,' + btoa(binary);
}

function getTexture(name) {
	let texture = Texture.all.find(t => t.name === name);
	if (texture) return texture;
	const data_url = syncDataURL(TEXTURE_BASE + name + '.png');
	texture = new Texture({ name: name, width: 16, height: 16 }).fromDataURL(data_url).add(false);
	texture.name = name;
	return texture;
}

function syncText(url) {
	const xhr = new XMLHttpRequest();
	xhr.open('GET', url, false);
	xhr.send(null);
	if (xhr.status !== 200 && xhr.status !== 0) {
		throw new Error('Cannot load ' + url + ' (' + xhr.status + ')');
	}
	return xhr.responseText;
}

export const MinecraftBlocks = {
	loaded: false,
	version: '',

	loadLibrary() {
		if (!libraryPromise) {
			libraryPromise = fetch(LIBRARY_URL).then(response => {
				if (!response.ok) throw new Error('Cannot load block library (' + response.status + ')');
				return response.json();
			}).then(data => {
				libraryBlocks = data.blocks || [];
				this.version = data.version || '';
				this.loaded = true;
				return libraryBlocks;
			});
		}
		return libraryPromise;
	},

	/** Loads the block list with a synchronous request (for MCP and scripts). */
	loadLibrarySync() {
		if (this.loaded) return libraryBlocks;
		const data = JSON.parse(syncText(LIBRARY_URL));
		libraryBlocks = data.blocks || [];
		this.version = data.version || '';
		this.loaded = true;
		return libraryBlocks;
	},

	getBlocks() {
		return libraryBlocks;
	},

	findBlock(id) {
		if (!id) return null;
		const want = String(id).toLowerCase().replace(/^minecraft:/, '').replace(/\s+/g, '_');
		return libraryBlocks.find(b => b.id === want) || libraryBlocks.find(b => b.name.toLowerCase() === String(id).toLowerCase()) || null;
	},

	search(query) {
		const q = String(query || '').toLowerCase().trim();
		if (!q) return libraryBlocks;
		return libraryBlocks.filter(b => b.id.includes(q) || b.name.toLowerCase().includes(q));
	},

	/**
	 * Add a Minecraft block to the open project.
	 * @param {string} id Block id or display name
	 * @param {{position?: number[], rotation?: number, select?: boolean, name?: string}} options
	 */
	addBlock(id, options = {}) {
		if (!window.Project || typeof Cube === 'undefined') {
			throw new Error('Open a project first');
		}
		const block = (typeof id === 'object' && id) ? id : this.findBlock(id);
		if (!block) throw new Error('Unknown Minecraft block: ' + id);

		const pos = (Array.isArray(options.position) && options.position.length === 3) ? options.position.map(Number) : [0, 0, 0];
		const extra_rotation = Number(options.rotation) || 0;
		const ry = (Number(block.ry) || 0) + extra_rotation;
		const rx = Number(block.rx) || 0;

		const textures = [];
		const tex_objects = block.textures.map(name => {
			const existing = Texture.all.find(t => t.name === name);
			if (existing) return existing;
			const tex = getTexture(name);
			textures.push(tex);
			return tex;
		});

		const cubes = [];
		Undo.initEdit({ outliner: true, elements: [], textures: textures.slice() });

		const group = new Group({
			name: options.name || block.name,
			origin: [pos[0] + 8, pos[1] + 8, pos[2] + 8],
			rotation: [rx, ry, 0],
		}).init();
		group.addTo('root');

		block.elements.forEach((element, index) => {
			const from = [element.f[0] + pos[0], element.f[1] + pos[1], element.f[2] + pos[2]];
			const to = [element.t[0] + pos[0], element.t[1] + pos[1], element.t[2] + pos[2]];
			const cube_defaults = {
				name: block.name + (block.elements.length > 1 ? ' ' + (index + 1) : ''),
				from: from,
				to: to,
			};
			if (element.r) {
				const axis_index = { x: 0, y: 1, z: 2 }[element.r[0]] ?? 1;
				const rotation = [0, 0, 0];
				rotation[axis_index] = element.r[1];
				cube_defaults.rotation = rotation;
				cube_defaults.origin = [element.r[2][0] + pos[0], element.r[2][1] + pos[1], element.r[2][2] + pos[2]];
			}
			const cube = new Cube(cube_defaults).init();
			cube.box_uv = false;
			cube.autouv = 0;
			for (const face in element.faces) {
				if (!Object.prototype.hasOwnProperty.call(element.faces, face)) continue;
				const data = element.faces[face];
				const tex = tex_objects[data[0]];
				const face_obj = cube.faces[face];
				if (!face_obj) continue;
				face_obj.texture = tex ? tex.uuid : null;
				const uv_scale_x = tex ? (tex.getUVWidth() / (tex.width || 16)) : 1;
				const uv_scale_y = tex ? (tex.getUVHeight() / (tex.height || 16)) : 1;
				face_obj.uv = [data[1] * uv_scale_x, data[2] * uv_scale_y, data[3] * uv_scale_x, data[4] * uv_scale_y];
				if (data[5]) face_obj.rotation = data[5];
			}
			cube.addTo(group);
			cubes.push(cube);
		});

		Undo.finishEdit('Add Minecraft block: ' + block.id, { outliner: true, elements: cubes, textures: textures });

		if (options.select !== false) {
			unselectAllElements();
			group.select();
		}
		Canvas.updateAll();
		return {
			ok: true,
			block: block.id,
			name: block.name,
			group: group.uuid,
			group_name: group.name,
			cubes: cubes.length,
			textures: tex_objects.map(t => t.name),
			position: pos,
		};
	},

	openDialog() {
		if (!window.Project) {
			Blockbench.showQuickMessage('Open or create a project first', 2500);
			return;
		}
		const dialog = new Dialog({
			id: 'minecraft_blocks',
			title: 'Minecraft Blocks ' + (this.version ? '(' + this.version + ')' : ''),
			width: 520,
			lines: [
				`<div style="display:flex;flex-direction:column;gap:6px;min-height:0;">
					<input id="mc_block_search" type="search" placeholder="Search blocks..." autocomplete="off" style="padding:8px 10px;font-size:15px;border-radius:6px;border:1px solid var(--color-border);background:var(--color-back);color:var(--color-text);" />
					<div id="mc_block_count" style="font-size:12px;opacity:0.7;"></div>
					<div id="mc_block_list" style="overflow-y:auto;max-height:60vh;display:flex;flex-direction:column;gap:2px;"></div>
				</div>`,
			],
			buttons: ['dialog.close'],
		});
		dialog.show();
		const search = dialog.object.querySelector('#mc_block_search');
		const list = dialog.object.querySelector('#mc_block_list');
		const count = dialog.object.querySelector('#mc_block_count');
		const MAX_SHOWN = 300;
		let debounce = null;

		const render = () => {
			const query = search.value;
			const results = MinecraftBlocks.search(query);
			count.textContent = results.length + ' blocks' + (results.length > MAX_SHOWN ? ' (showing first ' + MAX_SHOWN + ', type to narrow)' : '');
			list.innerHTML = '';
			results.slice(0, MAX_SHOWN).forEach(block => {
				const row = document.createElement('button');
				row.type = 'button';
				row.textContent = block.name;
				row.title = block.id;
				row.style.cssText = 'text-align:left;padding:8px 10px;border-radius:5px;border:none;background:var(--color-back);color:var(--color-text);cursor:pointer;font-size:14px;flex:0 0 auto;';
				row.addEventListener('click', () => {
					try {
						MinecraftBlocks.addBlock(block.id, { position: [0, 0, 0] });
						dialog.hide();
						Blockbench.showQuickMessage('Added ' + block.name, 1500);
					} catch (err) {
						Blockbench.showQuickMessage(String(err.message || err), 3000);
					}
				});
				list.appendChild(row);
			});
			if (!results.length) {
				const empty = document.createElement('div');
				empty.textContent = 'No block found';
				empty.style.cssText = 'padding:12px;opacity:0.7;';
				list.appendChild(empty);
			}
		};

		search.addEventListener('input', () => {
			clearTimeout(debounce);
			debounce = setTimeout(render, 120);
		});
		search.addEventListener('keydown', (event) => {
			if (event.key === 'Enter') {
				const results = MinecraftBlocks.search(search.value);
				if (results.length) {
					try {
						MinecraftBlocks.addBlock(results[0].id, { position: [0, 0, 0] });
						dialog.hide();
						Blockbench.showQuickMessage('Added ' + results[0].name, 1500);
					} catch (err) {
						Blockbench.showQuickMessage(String(err.message || err), 3000);
					}
				}
			}
		});

		count.textContent = 'Loading block library...';
		this.loadLibrary().then(() => {
			render();
			setTimeout(() => search.focus(), 50);
		}).catch(err => {
			count.textContent = 'Failed to load block library: ' + (err.message || err);
		});
	},
};

window.MinecraftBlocks = MinecraftBlocks;

new Action('add_minecraft_block', {
	name: 'Minecraft Block...',
	description: 'Add any Minecraft block into the project',
	icon: 'view_in_ar',
	category: 'tools',
	click() {
		MinecraftBlocks.openDialog();
	},
});
MenuBar.addAction(BarItems.add_minecraft_block, 'tools');
