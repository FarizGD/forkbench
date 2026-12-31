/**
 * Forkbench MCP tool API.
 * Every MCP tool runs through window.ForkbenchMCP.call(name, args).
 * The Android MCP server asks this module for the tool list (schemas()).
 */

function vec3(value, fallback) {
	if (Array.isArray(value) && value.length === 3) return value.map(Number);
	return fallback;
}

function requireProject() {
	if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready. Open a project first.');
}

function currentMode() {
	return (window.Modes && Modes.selected) ? Modes.selected.id : null;
}

function ensureAnimateMode() {
	if (window.Animator && Animator.open) return;
	const mode = window.Modes && Modes.options ? Modes.options.animate : null;
	if (!mode || (mode.condition && !Condition(mode.condition))) throw new Error('Animation mode is not available in this format');
	mode.select();
}

function findCube(a) {
	requireProject();
	let cube = null;
	if (a.uuid) cube = Cube.all.find(c => c.uuid === a.uuid);
	if (!cube && a.name) cube = Cube.all.find(c => c.name === a.name);
	if (!cube && a.cube_name) cube = Cube.all.find(c => c.name === a.cube_name);
	return cube;
}

function findGroup(a) {
	requireProject();
	let group = null;
	if (a.uuid) group = Group.all.find(g => g.uuid === a.uuid);
	if (!group && a.name) group = Group.all.find(g => g.name === a.name);
	if (!group && a.group_name) group = Group.all.find(g => g.name === a.group_name);
	if (!group && a.group) group = Group.all.find(g => g.uuid === a.group || g.name === a.group);
	return group;
}

function findAnimation(a) {
	if (!window.Animation) throw new Error('Animations are not available');
	let anim = null;
	if (a.animation_uuid) anim = Animation.all.find(x => x.uuid === a.animation_uuid);
	if (!anim && a.animation) anim = Animation.all.find(x => x.uuid === a.animation || x.name === a.animation);
	if (!anim) anim = Animation.selected;
	if (!anim && a.name) anim = Animation.all.find(x => x.name === a.name);
	if (!anim) throw new Error('No animation found');
	return anim;
}

function findBone(a, anim) {
	anim = anim || findAnimation(a);
	const nulls = window.NullObject ? NullObject.all : [];
	let node = null;
	if (a.bone_uuid) node = Group.all.find(g => g.uuid === a.bone_uuid) || nulls.find(n => n.uuid === a.bone_uuid);
	if (!node && a.bone) node = Group.all.find(g => g.uuid === a.bone || g.name === a.bone) || nulls.find(n => n.uuid === a.bone || n.name === a.bone);
	if (!node && a.group_uuid) node = Group.all.find(g => g.uuid === a.group_uuid);
	if (!node && a.group) node = Group.all.find(g => g.uuid === a.group || g.name === a.group);
	if (!node && Group.first_selected) node = Group.first_selected;
	if (!node) throw new Error('Bone not found. Pass bone (group name or uuid).');
	const animator = anim.getBoneAnimator(node);
	if (!animator) throw new Error('This element cannot be animated');
	return animator;
}

function keyboardChannel(channel) {
	const value = String(channel || 'rotation').toLowerCase();
	if (!['rotation', 'position', 'scale', 'timeline', 'particle', 'sound'].includes(value)) {
		throw new Error('Unknown channel: ' + channel);
	}
	return value;
}

function serializeKeyframe(kf) {
	return {
		uuid: kf.uuid,
		time: kf.time,
		channel: kf.channel,
		interpolation: kf.interpolation,
		value: [kf.get('x'), kf.get('y'), kf.get('z')],
		values: [kf.calc('x'), kf.calc('y'), kf.calc('z')],
		selected: !!kf.selected,
	};
}

function applyKeyframeValues(kf, a) {
	let value = a.value;
	if (a.x !== undefined || a.y !== undefined || a.z !== undefined) {
		value = [a.x !== undefined ? a.x : kf.calc('x'), a.y !== undefined ? a.y : kf.calc('y'), a.z !== undefined ? a.z : kf.calc('z')];
	}
	if (Array.isArray(value) && value.length === 3) {
		kf.set('x', Number(value[0]), 0);
		kf.set('y', Number(value[1]), 0);
		kf.set('z', Number(value[2]), 0);
		if (kf.data_points.length > 1) {
			kf.set('x', Number(value[0]), 1);
			kf.set('y', Number(value[1]), 1);
			kf.set('z', Number(value[2]), 1);
		}
	}
	if (a.interpolation) {
		if (!Keyframe.isEasing(a.interpolation) && !['linear', 'catmullrom', 'bezier', 'step'].includes(a.interpolation)) {
			throw new Error('Unknown interpolation: ' + a.interpolation);
		}
		kf.interpolation = a.interpolation;
	}
}

function syncDataURL(url) {
	const xhr = new XMLHttpRequest();
	xhr.open('GET', url, false);
	xhr.overrideMimeType('text/plain; charset=x-user-defined');
	xhr.send(null);
	if (xhr.status !== 200 && xhr.status !== 0) throw new Error('Cannot load ' + url + ' (' + xhr.status + ')');
	let binary = '';
	const response = xhr.responseText;
	for (let i = 0; i < response.length; i++) binary += String.fromCharCode(response.charCodeAt(i) & 0xff);
	return 'data:image/png;base64,' + btoa(binary);
}

const schemas = [
	// ----- Project -----
	{name: 'get_project_info', description: 'Get the open project: name, format, mode, counts, selection, animations.', inputSchema: {type: 'object', properties: {}}},
	{name: 'list_formats', description: 'List available model formats.', inputSchema: {type: 'object', properties: {}}},
	{name: 'get_state', description: 'Get the current editor state: mode, tool, selected tab, camera, timeline time.', inputSchema: {type: 'object', properties: {}}},
	{name: 'undo', description: 'Undo the last edit.', inputSchema: {type: 'object', properties: {}}},
	{name: 'redo', description: 'Redo the last undone edit.', inputSchema: {type: 'object', properties: {}}},
	{name: 'switch_mode', description: 'Switch editor mode: edit, paint, animate, display.', inputSchema: {type: 'object', properties: {mode: {type: 'string', enum: ['edit', 'paint', 'animate', 'display']}}, required: ['mode']}},
	{name: 'run_script', description: 'Run arbitrary synchronous JavaScript inside Forkbench with access to all Blockbench globals and APIs. Use this to call any function not covered by other tools. Return the JSON-serializable result with "return".', inputSchema: {type: 'object', properties: {code: {type: 'string', description: 'JavaScript code. Use return to send a result.'}, args: {type: 'object', description: 'Optional object available as the variable "args".'}}, required: ['code']}},

	// ----- Elements -----
	{name: 'list_elements', description: 'List cubes and/or groups with position, size and selection state.', inputSchema: {type: 'object', properties: {type: {type: 'string', enum: ['cube', 'group', 'all'], description: 'Default cube.'}}}},
	{name: 'create_cube', description: 'Create a cube, select it and add it to undo history.', inputSchema: {type: 'object', properties: {
		name: {type: 'string'}, size: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, position: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3},
		rotation: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, origin: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3},
		color: {type: 'integer'}, group: {type: 'string', description: 'Group name or uuid.'}, texture: {type: 'string', description: 'Texture name or uuid for all faces.'}
	}}},
	{name: 'update_cube', description: 'Change a cube: name, size, position, rotation, origin, color, visibility, texture, group.', inputSchema: {type: 'object', properties: {
		uuid: {type: 'string'}, name: {type: 'string'}, newName: {type: 'string'}, size: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3},
		position: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, rotation: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3},
		origin: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, color: {type: 'integer'}, visible: {type: 'boolean'},
		texture: {type: 'string'}, group: {type: 'string'}, faces: {type: 'object', description: 'Per-face texture: {north:"texture name", ...}'}
	}}},
	{name: 'select_elements', description: 'Select cubes and/or groups by name or uuid. Pass empty names to clear the selection.', inputSchema: {type: 'object', properties: {names: {type: 'array', items: {type: 'string'}}, groups: {type: 'array', items: {type: 'string'}}}}},
	{name: 'delete_elements', description: 'Delete cubes and/or groups by name or uuid. If names is empty, delete the selected elements.', inputSchema: {type: 'object', properties: {names: {type: 'array', items: {type: 'string'}}, groups: {type: 'array', items: {type: 'string'}}}}},
	{name: 'create_group', description: 'Create a group (bone) with name, origin and rotation.', inputSchema: {type: 'object', properties: {name: {type: 'string'}, origin: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, rotation: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, parent: {type: 'string'}}}},
	{name: 'update_group', description: 'Change a group: name, origin, rotation, color, visibility.', inputSchema: {type: 'object', properties: {uuid: {type: 'string'}, name: {type: 'string'}, newName: {type: 'string'}, origin: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, rotation: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, color: {type: 'integer'}, visible: {type: 'boolean'}}}},
	{name: 'delete_group', description: 'Delete a group and its children by name or uuid.', inputSchema: {type: 'object', properties: {uuid: {type: 'string'}, name: {type: 'string'}}}},

	// ----- Textures -----
	{name: 'list_textures', description: 'List textures in the open project.', inputSchema: {type: 'object', properties: {}}},
	{name: 'add_texture', description: 'Add a texture from a data URL or an asset path (for example assets/minecraft/blocks/stone.png).', inputSchema: {type: 'object', properties: {name: {type: 'string'}, data_url: {type: 'string'}, path: {type: 'string'}, width: {type: 'integer'}, height: {type: 'integer'}}, required: ['name']}},
	{name: 'update_texture', description: 'Change a texture: name, visibility, uv size.', inputSchema: {type: 'object', properties: {texture: {type: 'string', description: 'Texture name or uuid.'}, name: {type: 'string'}, newName: {type: 'string'}, visible: {type: 'boolean'}, width: {type: 'integer'}, height: {type: 'integer'}}}},
	{name: 'delete_texture', description: 'Delete a texture by name or uuid.', inputSchema: {type: 'object', properties: {texture: {type: 'string'}}, required: ['texture']}},
	{name: 'select_texture', description: 'Select a texture by name or uuid.', inputSchema: {type: 'object', properties: {texture: {type: 'string'}}, required: ['texture']}},

	// ----- Minecraft blocks -----
	{name: 'list_minecraft_blocks', description: 'List or search the Minecraft block library (Minecraft 26.4.1, 1236 blocks).', inputSchema: {type: 'object', properties: {query: {type: 'string'}, limit: {type: 'integer', description: 'Default 100, max 1000.'}}}},
	{name: 'add_minecraft_block', description: 'Add a Minecraft block with its real textures and shape into the project.', inputSchema: {type: 'object', properties: {id: {type: 'string', description: 'Block id or display name, e.g. stone, oak_stairs, grass_block.'}, position: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3, description: 'Block corner [x, y, z], default 0,0,0.'}, rotation: {type: 'number', description: 'Extra Y rotation in degrees.'}, name: {type: 'string'}, select: {type: 'boolean'}}, required: ['id']}},

	// ----- Animations & keyframes -----
	{name: 'list_animations', description: 'List animations in the project.', inputSchema: {type: 'object', properties: {}}},
	{name: 'create_animation', description: 'Create a new animation and select it. Switches to animate mode if needed.', inputSchema: {type: 'object', properties: {name: {type: 'string'}, length: {type: 'number', description: 'Length in seconds.'}, loop: {type: 'string', enum: ['once', 'loop', 'hold']}}}},
	{name: 'select_animation', description: 'Select an animation by uuid or name.', inputSchema: {type: 'object', properties: {uuid: {type: 'string'}, name: {type: 'string'}}}},
	{name: 'update_animation', description: 'Change an animation: name, length, loop.', inputSchema: {type: 'object', properties: {animation: {type: 'string'}, animation_uuid: {type: 'string'}, newName: {type: 'string'}, length: {type: 'number'}, loop: {type: 'string', enum: ['once', 'loop', 'hold']}}}},
	{name: 'delete_animation', description: 'Delete an animation by uuid or name.', inputSchema: {type: 'object', properties: {animation: {type: 'string'}, animation_uuid: {type: 'string'}}}},
	{name: 'play_animation', description: 'Start or pause timeline playback.', inputSchema: {type: 'object', properties: {play: {type: 'boolean', description: 'Default true.'}}}},
	{name: 'set_time', description: 'Set timeline time in seconds.', inputSchema: {type: 'object', properties: {time: {type: 'number'}}, required: ['time']}},
	{name: 'list_animators', description: 'List animated bones of an animation with keyframe counts.', inputSchema: {type: 'object', properties: {animation: {type: 'string'}, animation_uuid: {type: 'string'}}}},
	{name: 'list_keyframes', description: 'List keyframes of an animation, optionally only for one bone/channel.', inputSchema: {type: 'object', properties: {animation: {type: 'string'}, animation_uuid: {type: 'string'}, bone: {type: 'string'}, bone_uuid: {type: 'string'}, channel: {type: 'string', enum: ['rotation', 'position', 'scale', 'timeline', 'particle', 'sound']}}}},
	{name: 'create_keyframe', description: 'Create a keyframe for a bone channel with value [x,y,z] and interpolation/easing.', inputSchema: {type: 'object', properties: {
		animation: {type: 'string'}, animation_uuid: {type: 'string'}, bone: {type: 'string'}, bone_uuid: {type: 'string'},
		channel: {type: 'string', enum: ['rotation', 'position', 'scale'], description: 'Default rotation.'}, time: {type: 'number'},
		value: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3},
		interpolation: {type: 'string', enum: ['linear', 'ease', 'ease_in', 'ease_out', 'ease_in_out', 'snappy', 'catmullrom', 'bezier', 'step']},
		select: {type: 'boolean'}
	}, required: ['bone', 'time']}},
	{name: 'update_keyframe', description: 'Change a keyframe: time, value [x,y,z], interpolation/easing.', inputSchema: {type: 'object', properties: {
		animation: {type: 'string'}, animation_uuid: {type: 'string'}, bone: {type: 'string'}, bone_uuid: {type: 'string'}, channel: {type: 'string'},
		keyframe_uuid: {type: 'string'}, time: {type: 'number', description: 'Time of an existing keyframe.'}, newTime: {type: 'number'},
		value: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, x: {type: 'number'}, y: {type: 'number'}, z: {type: 'number'},
		interpolation: {type: 'string', enum: ['linear', 'ease', 'ease_in', 'ease_out', 'ease_in_out', 'snappy', 'catmullrom', 'bezier', 'step']}
	}, required: ['bone']}},
	{name: 'delete_keyframe', description: 'Delete a keyframe by uuid or time for a bone channel.', inputSchema: {type: 'object', properties: {animation: {type: 'string'}, animation_uuid: {type: 'string'}, bone: {type: 'string'}, bone_uuid: {type: 'string'}, channel: {type: 'string'}, keyframe_uuid: {type: 'string'}, time: {type: 'number'}}, required: ['bone']}},
	{name: 'set_keyframe_interpolation', description: 'Set interpolation/easing on selected keyframes, or all keyframes in an animation. Modes: linear, ease, ease_in, ease_out, ease_in_out, snappy, catmullrom, bezier, step.', inputSchema: {type: 'object', properties: {interpolation: {type: 'string', enum: ['linear', 'ease', 'ease_in', 'ease_out', 'ease_in_out', 'snappy', 'catmullrom', 'bezier', 'step'], description: 'Interpolation mode.'}, animation: {type: 'string'}, animation_uuid: {type: 'string'}, all: {type: 'boolean', description: 'Apply to all keyframes of the animation.'}, bone: {type: 'string'}, channel: {type: 'string'}}, required: ['interpolation']}},

	// ----- Settings, actions, UI -----
	{name: 'list_settings', description: 'List app settings and their values. Optional text filter.', inputSchema: {type: 'object', properties: {query: {type: 'string'}}}},
	{name: 'get_setting', description: 'Get one setting value by id.', inputSchema: {type: 'object', properties: {id: {type: 'string'}}, required: ['id']}},
	{name: 'set_setting', description: 'Change one setting by id.', inputSchema: {type: 'object', properties: {id: {type: 'string'}, value: {description: 'New value (string, number, boolean...).'}}, required: ['id', 'value']}},
	{name: 'list_actions', description: 'List Blockbench actions (commands) by id, name and category.', inputSchema: {type: 'object', properties: {query: {type: 'string'}, category: {type: 'string'}}}},
	{name: 'trigger_action', description: 'Run any Blockbench action/command by id (for example add_minecraft_block, record_model_gif, export, new_project, screenshot_model...).', inputSchema: {type: 'object', properties: {id: {type: 'string'}}, required: ['id']}},
	{name: 'list_modes', description: 'List editor modes.', inputSchema: {type: 'object', properties: {}}},
	{name: 'list_panels', description: 'List interface panels and whether they are open.', inputSchema: {type: 'object', properties: {}},
		},
	{name: 'toggle_panel', description: 'Open or close an interface panel by id.', inputSchema: {type: 'object', properties: {id: {type: 'string'}, open: {type: 'boolean'}}, required: ['id']}},

	// ----- Camera & export -----
	{name: 'get_camera', description: 'Get preview camera position, target, FOV and projection.', inputSchema: {type: 'object', properties: {}}},
	{name: 'set_camera', description: 'Move the preview camera.', inputSchema: {type: 'object', properties: {position: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, target: {type: 'array', items: {type: 'number'}, minItems: 3, maxItems: 3}, fov: {type: 'number'}, orthographic: {type: 'boolean'}}}},
	{name: 'render_preview', description: 'Render the preview again.', inputSchema: {type: 'object', properties: {}}},
	{name: 'screenshot', description: 'Take a screenshot of the preview and return it as a PNG data URL. Optional width/height in pixels.', inputSchema: {type: 'object', properties: {width: {type: 'integer'}, height: {type: 'integer'}, crop: {type: 'boolean'}}}},
	{name: 'export_video', description: 'Record and export an animation or turntable as MP4, WebM or GIF with FFmpeg. Starts a background job; use get_export_status to check it. Options: resolution, fps, length, quality.', inputSchema: {type: 'object', properties: {
		format: {type: 'string', enum: ['mp4', 'webm', 'gif'], description: 'Default mp4.'},
		length_mode: {type: 'string', enum: ['seconds', 'frames', 'animation', 'turntable'], description: 'Default animation when an animation is selected, else seconds.'},
		length: {type: 'number', description: 'Seconds or frames depending on length_mode. Default 3 seconds or the animation length.'},
		fps: {type: 'number', description: 'Default 24 for video, 20 for GIF.'},
		resolution: {type: 'array', items: {type: 'integer'}, minItems: 2, maxItems: 2, description: 'Output size in pixels, e.g. [720, 720]. Default: current viewport.'},
		quality: {type: 'string', enum: ['high', 'medium', 'low'], description: 'Video quality, default medium.'},
		play: {type: 'boolean', description: 'Play the selected animation while recording.'},
		background: {type: 'boolean', description: 'Fill the background with the color option.'},
		color: {type: 'string', description: 'Background color hex, e.g. #101018.'},
		pixelate: {type: 'integer', description: 'Pixel scale 1-8, default 1.'},
		show_gizmos: {type: 'boolean'},
		turnspeed: {type: 'number', description: 'Turntable rotation speed in degrees per second.'}
	}}},
	{name: 'get_export_status', description: 'Get the state of the last video/GIF export job.', inputSchema: {type: 'object', properties: {}}},
];

const handlers = {
	get_project_info() {
		requireProject();
		return {
			name: Project.name || '',
			format: (typeof Format !== 'undefined' && Format) ? Format.id : '',
			mode: currentMode(),
			cubes: Cube.all.length,
			groups: Group.all.length,
			textures: Texture.all.length,
			animations: (typeof Animation !== 'undefined' && Animation.all) ? Animation.all.length : 0,
			selected_animation: (typeof Animation !== 'undefined' && Animation.selected) ? Animation.selected.name : null,
			selected: Cube.selected.map(c => c.name || c.uuid),
			selected_groups: Group.multi_selected.map(g => g.name),
		};
	},
	list_formats() {
		const list = [];
		if (window.Formats) {
			for (const id in Formats) {
				const f = Formats[id];
				if (f && f.id) list.push({id: f.id, name: f.name || f.id});
			}
		} else if (window.Codecs) {
			for (const id in Codecs) {
				const c = Codecs[id];
				if (c && c.id) list.push({id: c.id, name: c.name || c.id});
			}
		}
		return {formats: list};
	},
	get_state() {
		requireProject();
		const preview = window.Preview && Preview.selected;
		return {
			mode: currentMode(),
			selected_tool: (typeof Toolbox !== 'undefined' && Toolbox.selected) ? Toolbox.selected.id : null,
			project: Project.name || '',
			format: Format ? Format.id : null,
			animator_open: !!(window.Animator && Animator.open),
			animation: (typeof Animation !== 'undefined' && Animation.selected) ? Animation.selected.name : null,
			time: (typeof Timeline !== 'undefined' && Timeline) ? Timeline.time : null,
			playing: (typeof Timeline !== 'undefined' && Timeline) ? !!Timeline.playing : false,
			camera: preview ? {
				position: preview.camera.position.toArray(),
				target: preview.controls.target.toArray(),
				orthographic: !!preview.isOrtho,
			} : null,
		};
	},
	undo() {
		requireProject();
		Undo.undo();
		return {ok: true};
	},
	redo() {
		requireProject();
		Undo.redo();
		return {ok: true};
	},
	switch_mode(a) {
		requireProject();
		const mode = window.Modes && Modes.options ? Modes.options[a.mode] : null;
		if (!mode) throw new Error('Unknown mode: ' + a.mode);
		if (mode.condition && !Condition(mode.condition)) throw new Error('Mode "' + a.mode + '" is not available in this format');
		mode.select();
		return {mode: currentMode()};
	},
	run_script(a) {
		if (!a.code || typeof a.code !== 'string') throw new Error('code is required');
		const fn = new Function('args', a.code);
		const result = fn(a.args || {});
		if (result === undefined) return {ok: true};
		if (result && typeof result.then === 'function') return {ok: true, async: true, note: 'The code returned a Promise. It runs in the background; check state with another tool.'};
		return result;
	},

	// Elements
	list_elements(a) {
		requireProject();
		const type = a.type || 'cube';
		const out = {};
		if (type === 'cube' || type === 'all') {
			out.cubes = Cube.all.map(c => ({
				uuid: c.uuid, name: c.name, from: c.from.slice(), to: c.to.slice(), origin: c.origin.slice(), rotation: c.rotation.slice(),
				color: c.color, visible: c.visibility, selected: !!c.selected, parent: c.parent ? c.parent.name : null,
				faces: Object.keys(c.faces).reduce((o, k) => { if (c.faces[k].texture) o[k] = c.faces[k].texture; return o; }, {}),
			}));
		}
		if (type === 'group' || type === 'all') {
			out.groups = Group.all.map(g => ({
				uuid: g.uuid, name: g.name, origin: g.origin.slice(), rotation: g.rotation.slice(), selected: !!g.selected, parent: g.parent ? g.parent.name : null,
				children: g.children ? g.children.length : 0,
			}));
		}
		out.selected = Cube.selected.map(c => c.name || c.uuid);
		out.selected_groups = Group.multi_selected.map(g => g.name);
		return out;
	},
	create_cube(a) {
		requireProject();
		const size = vec3(a.size, [1, 1, 1]);
		const pos = vec3(a.position, [0, 0, 0]);
		const textures = [];
		Undo.initEdit({ outliner: true, elements: [], textures: [], selection: true });
		const cube = new Cube({
			name: a.name || 'cube',
			from: pos.slice(),
			to: [pos[0] + size[0], pos[1] + size[1], pos[2] + size[2]],
		}).init();
		if (a.rotation) cube.rotation = vec3(a.rotation, [0, 0, 0]);
		if (a.origin) cube.origin = vec3(a.origin, [0, 0, 0]);
		if (typeof a.color === 'number') cube.color = a.color;
		if (a.group) {
			const group = findGroup({ group: a.group });
			if (group) cube.addTo(group);
		}
		if (a.texture) {
			const tex = Texture.all.find(t => t.uuid === a.texture || t.name === a.texture);
			if (!tex) throw new Error('Texture not found: ' + a.texture);
			cube.box_uv = false;
			for (const face in cube.faces) cube.faces[face].texture = tex.uuid;
			textures.push(tex);
		}
		if (!cube.box_uv) cube.mapAutoUV();
		unselectAllElements();
		cube.select();
		Canvas.updateView({ elements: [cube], element_aspects: { transform: true, geometry: true, faces: true } });
		Undo.finishEdit('MCP: add cube', { outliner: true, elements: [cube], selection: true });
		Blockbench.dispatchEvent('add_cube', { object: cube });
		return { ok: true, cube: { uuid: cube.uuid, name: cube.name, from: cube.from.slice(), to: cube.to.slice() } };
	},
	update_cube(a) {
		const cube = findCube(a);
		if (!cube) throw new Error('Cube not found: ' + (a.name || a.uuid || '(no name)'));
		Undo.initEdit({ elements: [cube] });
		if (typeof a.newName === 'string' && a.newName) cube.name = a.newName;
		if (Array.isArray(a.size) && a.size.length === 3) {
			const pos = vec3(a.position, cube.from.slice());
			cube.from = pos.slice();
			cube.to = [pos[0] + a.size[0], pos[1] + a.size[1], pos[2] + a.size[2]];
		}
		if (Array.isArray(a.position) && a.position.length === 3 && cube.to[0] - cube.from[0] === 0) {
			// keep position only if size given
		} else if (Array.isArray(a.position) && a.position.length === 3) {
			const sx = cube.to[0] - cube.from[0], sy = cube.to[1] - cube.from[1], sz = cube.to[2] - cube.from[2];
			cube.from = [a.position[0], a.position[1], a.position[2]];
			cube.to = [a.position[0] + sx, a.position[1] + sy, a.position[2] + sz];
		}
		if (Array.isArray(a.rotation) && a.rotation.length === 3) cube.rotation = [a.rotation[0], a.rotation[1], a.rotation[2]];
		if (Array.isArray(a.origin) && a.origin.length === 3) cube.origin = [a.origin[0], a.origin[1], a.origin[2]];
		if (typeof a.color === 'number') cube.color = a.color;
		if (typeof a.visible === 'boolean') cube.visibility = a.visible;
		const assignTex = (faceKey, name) => {
			if (!cube.faces[faceKey]) return;
			if (name === null || name === '') { cube.faces[faceKey].texture = null; return; }
			const tex = Texture.all.find(t => t.uuid === name || t.name === name);
			if (!tex) throw new Error('Texture not found: ' + name);
			cube.faces[faceKey].texture = tex.uuid;
		};
		if (a.texture) {
			cube.box_uv = false;
			for (const face in cube.faces) assignTex(face, a.texture);
		}
		if (a.faces && typeof a.faces === 'object') {
			cube.box_uv = false;
			for (const face in a.faces) assignTex(face, a.faces[face]);
		}
		if (a.group !== undefined) {
			if (!a.group) cube.addTo('root');
			else {
				const group = findGroup({ group: a.group });
				if (!group) throw new Error('Group not found: ' + a.group);
				cube.addTo(group);
			}
		}
		Canvas.updateView({ elements: [cube], element_aspects: { transform: true, geometry: true, faces: true } });
		Undo.finishEdit('MCP: update cube', { elements: [cube] });
		return { ok: true, cube: { uuid: cube.uuid, name: cube.name, from: cube.from.slice(), to: cube.to.slice() } };
	},
	select_elements(a) {
		requireProject();
		const names = Array.isArray(a.names) ? a.names : [];
		const groups = Array.isArray(a.groups) ? a.groups : [];
		unselectAllElements();
		const picked = [];
		names.forEach(n => {
			const c = Cube.all.find(x => x.uuid === n || x.name === n);
			if (c) { c.select(); picked.push(c.name || c.uuid); }
		});
		const picked_groups = [];
		groups.forEach(n => {
			const g = Group.all.find(x => x.uuid === n || x.name === n);
			if (g) { g.select(); picked_groups.push(g.name); }
		});
		Canvas.updateView({ elements: Cube.all, element_aspects: { transform: true } });
		return { selected: picked, selected_groups: picked_groups };
	},
	delete_elements(a) {
		requireProject();
		const names = Array.isArray(a.names) ? a.names : [];
		const group_names = Array.isArray(a.groups) ? a.groups : [];
		let targets = [];
		if (names.length) {
			names.forEach(n => {
				const c = Cube.all.find(x => x.uuid === n || x.name === n);
				if (c && targets.indexOf(c) < 0) targets.push(c);
			});
		} else if (!group_names.length) {
			targets = Cube.selected.slice();
		}
		let groups = [];
		group_names.forEach(n => {
			const g = Group.all.find(x => x.uuid === n || x.name === n);
			if (g && groups.indexOf(g) < 0) groups.push(g);
		});
		if (!targets.length && !groups.length) throw new Error('No element found or selected to delete');
		const deleted = targets.map(t => t.name || t.uuid).concat(groups.map(g => g.name));
		Undo.initEdit({ outliner: true, elements: targets.slice(), groups: groups.slice(), selection: true });
		targets.forEach(el => el.remove());
		groups.forEach(g => g.remove());
		Canvas.updateView({ elements: Cube.all, element_aspects: { transform: true, geometry: true, faces: true } });
		Undo.finishEdit('MCP: delete elements', { outliner: true, elements: targets.slice(), selection: true });
		return { deleted: deleted };
	},
	create_group(a) {
		requireProject();
		Undo.initEdit({ outliner: true, groups: [] });
		const group = new Group({
			name: a.name || 'group',
			origin: vec3(a.origin, [0, 0, 0]),
			rotation: vec3(a.rotation, [0, 0, 0]),
		}).init();
		if (a.parent) {
			const parent = findGroup({ group: a.parent });
			if (parent) group.addTo(parent);
		} else {
			group.addTo('root');
		}
		unselectAllElements();
		group.select();
		Undo.finishEdit('MCP: add group', { outliner: true, groups: [group] });
		return { ok: true, group: { uuid: group.uuid, name: group.name } };
	},
	update_group(a) {
		const group = findGroup(a);
		if (!group) throw new Error('Group not found: ' + (a.name || a.uuid || '(no name)'));
		Undo.initEdit({ outliner: true, groups: [group] });
		if (typeof a.newName === 'string' && a.newName) group.name = a.newName;
		if (Array.isArray(a.origin) && a.origin.length === 3) group.origin = [a.origin[0], a.origin[1], a.origin[2]];
		if (Array.isArray(a.rotation) && a.rotation.length === 3) group.rotation = [a.rotation[0], a.rotation[1], a.rotation[2]];
		if (typeof a.color === 'number') group.color = a.color;
		if (typeof a.visible === 'boolean') group.visibility = a.visible;
		Undo.finishEdit('MCP: update group', { outliner: true, groups: [group] });
		Canvas.updateAll();
		return { ok: true, group: { uuid: group.uuid, name: group.name, origin: group.origin.slice(), rotation: group.rotation.slice() } };
	},
	delete_group(a) {
		const group = findGroup(a);
		if (!group) throw new Error('Group not found: ' + (a.name || a.uuid || '(no name)'));
		const name = group.name;
		Undo.initEdit({ outliner: true, groups: [group] });
		group.remove();
		Undo.finishEdit('MCP: delete group', { outliner: true, groups: [] });
		Canvas.updateAll();
		return { deleted: name };
	},

	// Textures
	list_textures() {
		requireProject();
		return { textures: Texture.all.map(t => ({ uuid: t.uuid, name: t.name, width: t.width, height: t.height, selected: !!t.selected, visible: t.visible !== false })) };
	},
	add_texture(a) {
		requireProject();
		if (!a.name) throw new Error('name is required');
		let data_url = a.data_url;
		if (!data_url && a.path) data_url = syncDataURL(a.path);
		if (!data_url) throw new Error('Provide data_url or path');
		Undo.initEdit({ textures: [] });
		const tex = new Texture({ name: a.name, width: a.width || 16, height: a.height || 16 }).fromDataURL(data_url).add(false);
		tex.name = a.name;
		Undo.finishEdit('MCP: add texture', { textures: [tex] });
		Canvas.updateAll();
		return { ok: true, texture: { uuid: tex.uuid, name: tex.name } };
	},
	update_texture(a) {
		requireProject();
		const tex = Texture.all.find(t => t.uuid === a.texture || t.name === a.texture || t.name === a.name);
		if (!tex) throw new Error('Texture not found: ' + (a.texture || a.name));
		Undo.initEdit({ textures: [tex] });
		if (typeof a.newName === 'string' && a.newName) tex.name = a.newName;
		if (typeof a.visible === 'boolean') tex.visible = a.visible;
		if (typeof a.width === 'number') tex.width = a.width;
		if (typeof a.height === 'number') tex.height = a.height;
		Undo.finishEdit('MCP: update texture', { textures: [tex] });
		Canvas.updateAll();
		return { ok: true, texture: { uuid: tex.uuid, name: tex.name, width: tex.width, height: tex.height } };
	},
	delete_texture(a) {
		requireProject();
		const tex = Texture.all.find(t => t.uuid === a.texture || t.name === a.texture);
		if (!tex) throw new Error('Texture not found: ' + a.texture);
		Undo.initEdit({ textures: [tex] });
		tex.remove();
		Undo.finishEdit('MCP: delete texture', { textures: [] });
		Canvas.updateAll();
		return { deleted: tex.name };
	},
	select_texture(a) {
		requireProject();
		const tex = Texture.all.find(t => t.uuid === a.texture || t.name === a.texture);
		if (!tex) throw new Error('Texture not found: ' + a.texture);
		tex.select();
		return { selected: tex.name };
	},

	// Minecraft blocks
	list_minecraft_blocks(a) {
		if (!window.MinecraftBlocks) throw new Error('Minecraft block library is not loaded');
		window.MinecraftBlocks.loadLibrarySync();
		const limit = Math.clamp(Number(a.limit) || 100, 1, 1000);
		const all = a.query ? window.MinecraftBlocks.search(a.query) : window.MinecraftBlocks.getBlocks();
		return {
			version: window.MinecraftBlocks.version,
			total: all.length,
			blocks: all.slice(0, limit).map(b => ({ id: b.id, name: b.name })),
		};
	},
	add_minecraft_block(a) {
		if (!window.MinecraftBlocks) throw new Error('Minecraft block library is not loaded');
		window.MinecraftBlocks.loadLibrarySync();
		return window.MinecraftBlocks.addBlock(a.id, { position: a.position, rotation: a.rotation, name: a.name, select: a.select !== false });
	},

	// Animations
	list_animations() {
		requireProject();
		if (!window.Animation) return { animations: [] };
		return {
			selected: Animation.selected ? Animation.selected.name : null,
			animations: Animation.all.map(anim => ({
				uuid: anim.uuid, name: anim.name, length: anim.length, loop: anim.loop, selected: !!anim.selected, playing: !!anim.playing,
				animators: Object.keys(anim.animators || {}).length,
			})),
		};
	},
	create_animation(a) {
		requireProject();
		ensureAnimateMode();
		const anim = new Animation({ name: a.name || 'animation', length: Number(a.length) || 1, loop: a.loop || 'once' });
		anim.add(true);
		anim.select();
		return { ok: true, animation: { uuid: anim.uuid, name: anim.name, length: anim.length, loop: anim.loop } };
	},
	select_animation(a) {
		requireProject();
		const anim = findAnimation(a);
		ensureAnimateMode();
		anim.select();
		return { selected: anim.name, uuid: anim.uuid };
	},
	update_animation(a) {
		const anim = findAnimation(a);
		Undo.initEdit({ animations: [anim] });
		if (typeof a.newName === 'string' && a.newName) anim.name = a.newName;
		if (typeof a.length === 'number') anim.length = a.length;
		if (a.loop && ['once', 'loop', 'hold'].includes(a.loop)) anim.loop = a.loop;
		Undo.finishEdit('MCP: update animation', { animations: [anim] });
		return { ok: true, animation: { uuid: anim.uuid, name: anim.name, length: anim.length, loop: anim.loop } };
	},
	delete_animation(a) {
		const anim = findAnimation(a);
		const name = anim.name;
		anim.remove(true);
		return { deleted: name };
	},
	play_animation(a) {
		requireProject();
		if (!Animator.open) throw new Error('Open animate mode first');
		if (a.play === false) Timeline.pause();
		else Timeline.start();
		return { playing: !!Timeline.playing };
	},
	set_time(a) {
		requireProject();
		if (typeof Timeline === 'undefined') throw new Error('Timeline is not available');
		ensureAnimateMode();
		Timeline.setTime(Number(a.time) || 0);
		Animator.preview(false);
		return { time: Timeline.time };
	},
	list_animators(a) {
		const anim = findAnimation(a);
		const out = [];
		for (const uuid in anim.animators) {
			const animator = anim.animators[uuid];
			const bone = animator.getGroup ? animator.getGroup() : null;
			const counts = {};
			for (const channel in animator.channels) {
				if (Array.isArray(animator[channel])) counts[channel] = animator[channel].length;
			}
			out.push({ uuid: uuid, bone: bone ? bone.name : animator.name || uuid, type: animator.type || 'bone', channels: counts });
		}
		return { animation: anim.name, animators: out };
	},
	list_keyframes(a) {
		const anim = findAnimation(a);
		if (a.bone || a.bone_uuid) {
			const bone_channel = keyboardChannel(a.channel);
			const animator = findBone(a, anim);
			const channel = a.channel ? bone_channel : null;
			const keyframes = [];
			(animator.channels ? Object.keys(animator.channels) : []).forEach(ch => {
				if (channel && ch !== channel) return;
				if (!Array.isArray(animator[ch])) return;
				animator[ch].forEach(kf => keyframes.push(Object.assign({ bone: animator.name || '', channel: ch }, serializeKeyframe(kf))));
			});
			return { animation: anim.name, bone: animator.name || '', keyframes: keyframes };
		}
		const keyframes = [];
		for (const uuid in anim.animators) {
			const animator = anim.animators[uuid];
			for (const ch in animator.channels) {
				if (!Array.isArray(animator[ch])) continue;
				animator[ch].forEach(kf => keyframes.push(Object.assign({ bone_uuid: uuid, bone: animator.name || '', channel: ch }, serializeKeyframe(kf))));
			}
		}
		return { animation: anim.name, keyframes: keyframes };
	},
	create_keyframe(a) {
		const anim = findAnimation(a);
		ensureAnimateMode();
		const animator = findBone(a, anim);
		const channel = keyboardChannel(a.channel || 'rotation');
		if (!animator.channels[channel]) throw new Error('Channel "' + channel + '" is not available on this bone');
		const value = vec3(a.value, null);
		const data = { x: 0, y: 0, z: 0 };
		if (value) { data.x = value[0]; data.y = value[1]; data.z = value[2]; }
		const kf = animator.createKeyframe(value ? data : null, Number(a.time) || 0, channel, true, a.select !== false);
		if (a.interpolation) {
			if (!Keyframe.isEasing(a.interpolation) && !['linear', 'catmullrom', 'bezier', 'step'].includes(a.interpolation)) throw new Error('Unknown interpolation: ' + a.interpolation);
			kf.interpolation = a.interpolation;
		}
		if (kf.selected) updateKeyframeSelection();
		Animator.preview();
		return { ok: true, keyframe: serializeKeyframe(kf), bone: animator.name || '', channel: channel };
	},
	update_keyframe(a) {
		const anim = findAnimation(a);
		const animator = findBone(a, anim);
		const channel = keyboardChannel(a.channel || 'rotation');
		const list = animator[channel] || [];
		let kf = null;
		if (a.keyframe_uuid) kf = list.find(k => k.uuid === a.keyframe_uuid);
		if (!kf && typeof a.time === 'number') kf = list.slice().sort((x, y) => Math.abs(x.time - a.time) - Math.abs(y.time - a.time))[0];
		if (!kf) throw new Error('Keyframe not found');
		Undo.initEdit({ keyframes: [kf] });
		applyKeyframeValues(kf, a);
		if (typeof a.newTime === 'number') kf.time = Timeline.snapTime(a.newTime);
		Undo.finishEdit('MCP: update keyframe', { keyframes: [kf] });
		updateKeyframeSelection();
		Animator.preview();
		return { ok: true, keyframe: serializeKeyframe(kf) };
	},
	delete_keyframe(a) {
		const anim = findAnimation(a);
		const animator = findBone(a, anim);
		const channel = keyboardChannel(a.channel || 'rotation');
		const list = animator[channel] || [];
		let kf = null;
		if (a.keyframe_uuid) kf = list.find(k => k.uuid === a.keyframe_uuid);
		if (!kf && typeof a.time === 'number') kf = list.slice().sort((x, y) => Math.abs(x.time - a.time) - Math.abs(y.time - a.time))[0];
		if (!kf) throw new Error('Keyframe not found');
		const uuid = kf.uuid;
		Undo.initEdit({ keyframes: [kf] });
		kf.remove();
		Undo.finishEdit('MCP: delete keyframe', { keyframes: [] });
		Animator.preview();
		return { deleted: uuid };
	},
	set_keyframe_interpolation(a) {
		const mode = a.interpolation;
		if (!Keyframe.isEasing(mode) && !['linear', 'catmullrom', 'bezier', 'step'].includes(mode)) throw new Error('Unknown interpolation: ' + mode);
		ensureAnimateMode();
		let targets = [];
		if (a.all) {
			const anim = findAnimation(a);
			for (const uuid in anim.animators) {
				const animator = anim.animators[uuid];
				for (const ch in animator.channels) {
					if (a.bone) {
						const b = Group.all.find(g => g.uuid === uuid || g.name === a.bone);
						if (!b || b.uuid !== uuid) continue;
					}
					if (a.channel && ch !== a.channel) continue;
					if (Array.isArray(animator[ch])) targets.push(...animator[ch]);
				}
			}
		} else if (a.bone) {
			const anim = findAnimation(a);
			const animator = findBone(a, anim);
			for (const ch in animator.channels) {
				if (a.channel && ch !== a.channel) continue;
				if (Array.isArray(animator[ch])) targets.push(...animator[ch]);
			}
		} else {
			targets = Timeline.selected.slice();
		}
		if (!targets.length) throw new Error('No keyframes to change. Select keyframes or set all=true.');
		Undo.initEdit({ keyframes: targets });
		targets.forEach(kf => {
			kf.interpolation = mode;
			if (mode !== 'bezier') {
				Keyframe.properties.bezier_left_time.reset(kf);
				Keyframe.properties.bezier_left_value.reset(kf);
				Keyframe.properties.bezier_right_time.reset(kf);
				Keyframe.properties.bezier_right_value.reset(kf);
			}
		});
		Undo.finishEdit('MCP: change keyframe interpolation', { keyframes: targets });
		updateKeyframeSelection();
		Animator.preview();
		return { ok: true, interpolation: mode, count: targets.length };
	},

	// Settings and actions
	list_settings(a) {
		const q = String(a.query || '').toLowerCase();
		const out = {};
		for (const id in settings) {
			const s = settings[id];
			if (!s || s.category === 'hidden') continue;
			if (q && !id.toLowerCase().includes(q)) continue;
			out[id] = { value: s.value, name: s.name || id, category: s.category || '' };
		}
		return { settings: out };
	},
	get_setting(a) {
		const s = settings[a.id];
		if (!s) throw new Error('Unknown setting: ' + a.id);
		return { id: a.id, value: s.value, name: s.name || a.id };
	},
	set_setting(a) {
		const s = settings[a.id];
		if (!s) throw new Error('Unknown setting: ' + a.id);
		const before = s.value;
		s.set(a.value);
		return { id: a.id, before: before, value: s.value };
	},
	list_actions(a) {
		const q = String(a.query || '').toLowerCase();
		const out = [];
		for (const id in BarItems) {
			const item = BarItems[id];
			if (!item || item.type !== 'action') continue;
			if (a.category && item.category !== a.category) continue;
			if (q && !id.toLowerCase().includes(q) && !(item.name || '').toLowerCase().includes(q)) continue;
			out.push({ id: id, name: item.name || id, category: item.category || '' });
		}
		return { actions: out };
	},
	trigger_action(a) {
		const item = BarItems[a.id];
		if (!item) throw new Error('Unknown action: ' + a.id);
		const ok = item.trigger();
		return { action: a.id, triggered: ok !== false };
	},
	list_modes() {
		const out = [];
		if (window.Modes && Modes.options) {
			for (const id in Modes.options) {
				const m = Modes.options[id];
				if (m && m.id) out.push({ id: m.id, name: m.name || m.id, available: !m.condition || !!Condition(m.condition), selected: currentMode() === m.id });
			}
		}
		return { modes: out };
	},
	list_panels() {
		const out = [];
		if (window.Panels) {
			for (const id in Panels) {
				const p = Panels[id];
				if (p && p.id) out.push({ id: p.id, name: p.name || p.id, open: !!p.isVisible ? p.isVisible() : !!p.visible });
			}
		}
		return { panels: out };
	},
	toggle_panel(a) {
		if (!window.Panels) throw new Error('Panels are not available');
		const p = Panels[a.id];
		if (!p) throw new Error('Unknown panel: ' + a.id);
		const visible = p.isVisible ? p.isVisible() : p.visible;
		const want = a.open === undefined ? !visible : a.open;
		if (want && p.open) p.open();
		else if (!want && p.close) p.close();
		else if (p.toggle && (a.open === undefined)) p.toggle();
		return { id: a.id, open: p.isVisible ? p.isVisible() : !!p.visible };
	},

	// Camera and export
	get_camera() {
		requireProject();
		const p = Preview.selected;
		if (!p) throw new Error('Preview is not ready');
		return {
			position: p.camera.position.toArray(),
			target: p.controls.target.toArray(),
			fov: p.camPers ? p.camPers.fov : null,
			orthographic: !!p.isOrtho,
			size: [p.width, p.height],
		};
	},
	set_camera(a) {
		requireProject();
		const p = Preview.selected;
		if (!p) throw new Error('Preview is not ready');
		if (Array.isArray(a.position) && a.position.length === 3) p.camera.position.set(a.position[0], a.position[1], a.position[2]);
		if (Array.isArray(a.target) && a.target.length === 3) p.controls.target.set(a.target[0], a.target[1], a.target[2]);
		if (typeof a.fov === 'number' && p.camPers) p.camPers.fov = a.fov;
		if (typeof a.orthographic === 'boolean') p.setProjectionMode(a.orthographic);
		if (p.controls.update) p.controls.update();
		p.render();
		return handlers.get_camera();
	},
	render_preview() {
		requireProject();
		if (Preview.selected) Preview.selected.render();
		return { ok: true };
	},
	screenshot(a) {
		requireProject();
		const preview = Preview.selected;
		if (!preview) throw new Error('Preview is not ready');
		let data_url = null;
		const options = { crop: a.crop !== false };
		if (a.width) options.width = Number(a.width);
		if (a.height) options.height = Number(a.height);
		Screencam.screenshotPreview(preview, options, (url) => { data_url = url; });
		if (!data_url) throw new Error('Screenshot failed');
		return { ok: true, data_url: data_url };
	},
	export_video(a) {
		requireProject();
		if (!window.Screencam) throw new Error('Screencam is not available');
		const format = ['mp4', 'webm', 'gif'].includes(a.format) ? a.format : 'mp4';
		const anim = (typeof Animation !== 'undefined' && Animation.selected) ? Animation.selected : null;
		const options = { format: format };
		if (a.length_mode) options.length_mode = a.length_mode;
		else if (anim && anim.length > 0 && a.length === undefined) options.length_mode = 'animation';
		else options.length_mode = 'seconds';
		if (a.length !== undefined) options.length = Number(a.length);
		else if (options.length_mode === 'animation' && anim) options.length = anim.length;
		else options.length = 3;
		if (a.fps !== undefined) options.fps = Number(a.fps);
		else options.fps = format === 'gif' ? 20 : 24;
		if (Array.isArray(a.resolution) && a.resolution.length === 2) options.resolution = a.resolution.map(Number);
		if (a.quality) options.quality = a.quality;
		if (typeof a.play === 'boolean') options.play = a.play;
		else options.play = options.length_mode === 'animation';
		if (a.background) options.background = a.color || '#000000';
		if (Number(a.pixelate)) options.pixelate = Number(a.pixelate);
		if (typeof a.show_gizmos === 'boolean') options.show_gizmos = a.show_gizmos;
		if (typeof a.turnspeed === 'number') options.turnspeed = a.turnspeed;

		Screencam.active_video_export = { phase: 'starting', format: format, frames: 0, output: null, error: null };
		try {
			const mime = format === 'gif' ? 'image/gif' : (format === 'webm' ? 'video/webm' : 'video/mp4');
			const base_name = (window.Project && Project.name ? Project.name.replace(/\.geo$/, '') : 'animation');
			const on_done = (data_url) => {
				try {
					const binary = atob(data_url.slice(data_url.indexOf(',') + 1));
					const bytes = new Uint8Array(binary.length);
					for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
					Blockbench.export({
						resource_id: 'video_export',
						type: 'Video',
						extensions: [format],
						name: base_name,
						content: new Blob([bytes], { type: mime }),
						savetype: 'binary',
					});
				} catch (err) {
					console.error('MCP video export save failed', err);
					if (Screencam.active_video_export) {
						Screencam.active_video_export.phase = 'error';
						Screencam.active_video_export.error = String(err && err.message || err);
					}
				}
			};
			Screencam.createGif(options, on_done);
			const button = document.querySelector('.gif_record_button');
			if (button) button.click();
			else Screencam.active_video_export = { phase: 'error', format: format, error: 'Record button was not found', output: null };
		} catch (err) {
			Screencam.active_video_export = { phase: 'error', format: format, error: String(err && err.message || err), output: null };
			throw err;
		}
		return { started: true, format: format, options: options };
	},
	get_export_status() {
		const job = (window.Screencam && Screencam.active_video_export) ? Screencam.active_video_export : null;
		return job ? Object.assign({}, job) : { phase: 'idle' };
	},
};

window.ForkbenchMCP = {
	schemas() {
		return schemas;
	},
	toolNames() {
		return Object.keys(handlers);
	},
	call(name, args) {
		const handler = handlers[name];
		if (!handler) throw new Error('Unknown tool: ' + name);
		return handler(args || {});
	},
};
