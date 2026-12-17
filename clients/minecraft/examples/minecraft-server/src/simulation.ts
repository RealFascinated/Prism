import { Actor, type Point } from "prism-analytics-client"

type Emit = (name: string, value: number | undefined, properties: Point["properties"], actorId?: string) => void

export interface TimedPoint extends Point {
	timestamp: Date
}

const MAX_PLAYERS = 60
const PLAYER_POOL_SIZE = 200
const PEAK_HOUR_UTC = 20
const WORLDS = ["overworld", "overworld", "overworld", "nether", "end"]
const DEATH_CAUSES = [
	"zombie",
	"skeleton",
	"creeper",
	"fall",
	"lava",
	"drowning",
	"starvation",
	"void",
	"enderman",
	"explosion",
]
const COMMANDS = [
	"home",
	"home",
	"home",
	"spawn",
	"spawn",
	"tpa",
	"msg",
	"warp",
	"sethome",
	"balance",
	"kit",
	"gamemode",
]
const FIRST_ACTIONS = [
	"command",
	"command",
	"command",
	"menu",
	"menu",
	"death",
	"daily_claim",
	"daily_claim",
	"crate_open",
	"shop_sell",
	"level_up",
	"shop_buy",
	"claim",
]
const NEW_PLAYERS_PER_MINUTE = 4
const ADJECTIVES = [
	"Swift", "Brave", "Lazy", "Mighty", "Silent", "Cosmic", "Frozen", "Crimson",
	"Golden", "Shadow", "Lucky", "Wild", "Rusty", "Sneaky", "Tiny", "Ancient",
	"Pixel", "Cursed", "Blazing", "Mellow",
]
const NOUNS = [
	"Creeper", "Miner", "Builder", "Wolf", "Dragon", "Knight", "Fox", "Ranger",
	"Wizard", "Golem", "Panda", "Falcon", "Slime", "Pirate", "Ninja", "Villager",
	"Ghost", "Smith", "Hunter", "Raider",
]

const playerNames = Array.from(
	{ length: PLAYER_POOL_SIZE },
	(_, index) =>
		`${ADJECTIVES[index % ADJECTIVES.length]}${NOUNS[Math.floor(index / ADJECTIVES.length) % NOUNS.length]}${index}`
)

function randomBetween(minimum: number, maximum: number): number {
	return minimum + Math.random() * (maximum - minimum)
}

function pick<T>(items: T[]): T {
	return items[Math.floor(Math.random() * items.length)] as T
}

function clamp(value: number, minimum: number, maximum: number): number {
	return Math.min(maximum, Math.max(minimum, value))
}

function round(value: number, decimals: number): number {
	const factor = 10 ** decimals
	return Math.round(value * factor) / factor
}

function nameHash(name: string): number {
	let hash = 0
	for (const character of name) {
		hash = (hash * 31 + character.charCodeAt(0)) >>> 0
	}
	return hash
}

/** Evening-weighted daily curve between 0 and 1, peaking at `PEAK_HOUR_UTC`. */
function dailyFactor(time: Date): number {
	const hour = time.getUTCHours() + time.getUTCMinutes() / 60
	return (Math.sin(((hour - PEAK_HOUR_UTC + 6) / 24) * 2 * Math.PI) + 1) / 2
}

/**
 * One simulated Minecraft server. Each `step` advances its state to the given time and returns
 * the telemetry for it, so the same model drives both backfilled history and live ticks.
 */
export class ServerSimulation {
	private readonly capacity: number
	private readonly online = new Set<number>()
	private walk = 0
	private lagTicksLeft = 0
	private memoryMb = randomBetween(2200, 3500)
	private memoryLimitMb = randomBetween(5500, 6000)
	private lastTime: Date | undefined
	private newPlayerCount = 0
	private readonly leavingNewPlayers: { actorId: string; leavesAt: number; playtimeMs: number }[] = []

	constructor(private readonly serverName: string) {
		this.capacity = 25 + (nameHash(serverName) % 30)
	}

	step(time: Date): TimedPoint[] {
		const elapsedSeconds = this.lastTime ? (time.getTime() - this.lastTime.getTime()) / 1000 : 10
		this.lastTime = time
		const points: TimedPoint[] = []
		const server = this.serverName
		const emit: Emit = (name, value, properties, actorId) => {
			const actor = actorId === undefined ? undefined : new Actor("actor", actorId)
			points.push({ name, value, properties: { server, ...properties }, actor, timestamp: time })
		}

		this.movePlayers(time, emit)
		const players = this.online.size

		if (this.lagTicksLeft > 0) {
			this.lagTicksLeft -= 1
		} else if (Math.random() < 0.015) {
			this.lagTicksLeft = 2 + Math.floor(Math.random() * 4)
		}
		const lagging = this.lagTicksLeft > 0
		const tps = lagging
			? randomBetween(15, 18)
			: Math.random() < 0.85
				? randomBetween(19.8, 20)
				: randomBetween(19.4, 19.8)
		const mspt = clamp(
			randomBetween(17, 22) + players * 0.12 + (20 - tps) * 6 + (lagging ? randomBetween(0, 6) : 0),
			20,
			90
		)

		this.memoryMb += elapsedSeconds * (2 + players * 0.25) * randomBetween(0.7, 1.3)
		if (this.memoryMb > this.memoryLimitMb) {
			this.memoryMb = randomBetween(2200, 2800)
			this.memoryLimitMb = randomBetween(5500, 6000)
		}

		emit("tps", round(tps, 2), undefined)
		emit("mspt", round(mspt, 1), undefined)
		emit("player_count", players, undefined)
		emit("loaded_chunks", Math.round(400 + players * 45 + randomBetween(-30, 30)), undefined)
		emit("memory_used_mb", Math.round(this.memoryMb), undefined)
		emit("entities", Math.round(800 + players * 60 + randomBetween(-80, 80)), undefined)

		this.emitActivity(emit)
		this.emitNewPlayers(time, elapsedSeconds, emit)
		return points
	}

	private movePlayers(time: Date, emit: Emit): void {
		this.walk = clamp(this.walk + randomBetween(-1.5, 1.5), -6, 6)
		const target = clamp(Math.round(3 + dailyFactor(time) * this.capacity + this.walk), 0, MAX_PLAYERS)
		const delta = clamp(target - this.online.size, -3, 3)
		const changes = Math.random() < 0.7 ? delta : Math.sign(delta)
		for (let i = 0; i < Math.abs(changes); i++) {
			if (changes > 0) {
				const index = this.pickOffline()
				if (index === undefined) {
					return
				}
				this.online.add(index)
				emit(
					"player_join",
					1,
					{ world: pick(WORLDS), platform: playerPlatform(index) },
					playerId(index)
				)
			} else {
				const index = pick([...this.online])
				this.online.delete(index)
				emit(
					"player_quit",
					1,
					{
						world: pick(WORLDS),
						platform: playerPlatform(index),
						lifetime_sessions: 2 + Math.floor(Math.random() * 40),
						is_staff: index % 25 === 0,
						server_type: this.serverType(),
						player_playtime_active_ms: Math.round(randomBetween(5, 120) * 60_000),
					},
					playerId(index)
				)
			}
		}
	}

	private serverType(): string {
		return this.serverName.toUpperCase()
	}

	/**
	 * Fresh players who join, usually do one first thing, and quit again within minutes, so
	 * the "first things new players do" table has actions and a cohort of one-session players.
	 */
	private emitNewPlayers(time: Date, elapsedSeconds: number, emit: Emit): void {
		const expected = (NEW_PLAYERS_PER_MINUTE * (0.5 + dailyFactor(time)) * elapsedSeconds) / 60
		for (let i = 0; i < Math.floor(expected) + (Math.random() < expected % 1 ? 1 : 0); i++) {
			const actorId = `newplayer_${this.serverName}_${time.getTime()}_${this.newPlayerCount++}`
			if (Math.random() < 0.85) {
				emit("first-action", 1, { action: pick(FIRST_ACTIONS) }, actorId)
			}
			const playtimeMs = Math.round(randomBetween(0.5, 8) * 60_000)
			this.leavingNewPlayers.push({ actorId, leavesAt: time.getTime() + playtimeMs, playtimeMs })
		}
		for (let i = this.leavingNewPlayers.length - 1; i >= 0; i--) {
			const leaving = this.leavingNewPlayers[i] as (typeof this.leavingNewPlayers)[number]
			if (leaving.leavesAt > time.getTime()) {
				continue
			}
			this.leavingNewPlayers.splice(i, 1)
			emit(
				"player_quit",
				1,
				{
					world: pick(WORLDS),
					platform: "java",
					lifetime_sessions: 1,
					is_staff: false,
					server_type: this.serverType(),
					player_playtime_active_ms: Math.round(leaving.playtimeMs * randomBetween(0.6, 0.95)),
				},
				leaving.actorId
			)
		}
	}

	private pickOffline(): number | undefined {
		if (this.online.size >= PLAYER_POOL_SIZE) {
			return undefined
		}
		let index = Math.floor(Math.random() * PLAYER_POOL_SIZE)
		while (this.online.has(index)) {
			index = (index + 1) % PLAYER_POOL_SIZE
		}
		return index
	}

	private emitActivity(emit: Emit): void {
		const players = [...this.online]
		if (players.length === 0) {
			return
		}
		const roll = (chancePerPlayer: number): number =>
			Math.min(3, Math.floor(players.length * chancePerPlayer + Math.random()))
		for (let i = 0; i < roll(0.08); i++) {
			emit("chat_message", 1, undefined, playerId(pick(players)))
		}
		for (let i = 0; i < roll(0.015); i++) {
			emit("player_death", 1, { cause: pick(DEATH_CAUSES) }, playerId(pick(players)))
		}
		for (let i = 0; i < roll(0.05); i++) {
			emit("command_run", 1, { command: pick(COMMANDS) }, playerId(pick(players)))
		}
	}
}

function playerId(index: number): string {
	return `player_${playerNames[index]}`
}

function playerPlatform(index: number): string {
	return index % 4 === 0 ? "bedrock" : "java"
}
