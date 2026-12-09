<script setup>
import { copyText } from '@/utils/copyText'
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import UserNavbar from '@/components/UserNavbar.vue'
import GameService from '@/services/GameService'
import { userAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const authStore = userAuthStore()
const gameId = route.params.id

const game = ref(null)
const isLoading = ref(true)
const isStarting = ref(false)
const startError = ref('')
const flagInput = ref('')
const flagMessage = ref('')
const flagError = ref(false)
const challenges = ref([])
const defeatLog = ref([])
const credentials = ref(null)
// '' | 'copied' | 'failed', shown on the copy button for two seconds
const copyState = ref('')

const difficultyColor = (name) => {
  const c = challenges.value.find((ch) => ch.name === name)
  if (!c) return '#6B7280'
  if (c.difficulty <= 1) return '#00C853'
  if (c.difficulty === 2) return '#FCD34D'
  return '#DC0B00'
}

const difficultyLabel = (name) => {
  const c = challenges.value.find((ch) => ch.name === name)
  if (!c) return 'Unknown'
  if (c.difficulty <= 1) return 'Easy'
  if (c.difficulty === 2) return 'Medium'
  return 'Hard'
}

const currentUsername = computed(() => {
  const user = authStore.currentUser
  return user?.username ?? user?.player ?? null
})

const isCreator = computed(() => {
  return game.value?.createdBy === currentUsername.value
})

const isStarted = computed(() => {
  return game.value?.startedAt != null
})

const isFinished = computed(() => {
  return game.value?.finishedAt != null
})

const winnerTeam = computed(() => {
  return game.value?.winnerTeam
})

const teams = computed(() => {
  return game.value?.teams ?? []
})

const myTeam = computed(() => {
  return teams.value.find((t) => t.members?.some((m) => m.username === currentUsername.value))
})

const isDefeated = computed(() => {
  return myTeam.value?.defeated === true
})

const sortedTeams = computed(() => {
  return [...teams.value].sort((a, b) => (b.score || 0) - (a.score || 0))
})

const disqualifiedTeams = computed(() => {
  return teams.value.filter((t) => t.disqualified)
})

// A game ended by disqualifying every team (a one-team game) has no winner,
// but calling that a draw would be wrong
const everyTeamDisqualified = computed(() => {
  return teams.value.length > 0 && disqualifiedTeams.value.length === teams.value.length
})

const fetchDefeatLog = async () => {
  try {
    const res = await GameService.getDefeatLog(gameId)
    defeatLog.value = res.data
  } catch (e) {
    console.error('Failed to fetch defeat log:', e)
  }
}

const fetchCredentials = async () => {
  try {
    const res = await GameService.getCredentials(gameId)
    credentials.value = res.data
  } catch (e) {
    console.error('Failed to fetch credentials:', e)
  }
}

const copyPassword = async () => {
  if (!credentials.value?.rootPassword) return
  copyState.value = (await copyText(credentials.value.rootPassword)) ? 'copied' : 'failed'
  setTimeout(() => {
    copyState.value = ''
  }, 2000)
}

const fetchGame = async (silent = false) => {
  if (!silent) isLoading.value = true
  try {
    const response = await GameService.getGame(gameId)
    game.value = response.data
    if (response.data?.startedAt) {
      await fetchCredentials()
      await fetchDefeatLog()
    }
  } catch (error) {
    console.error('Failed to fetch game:', error)
  } finally {
    if (!silent) isLoading.value = false
  }
}

const startGame = async () => {
  if (!confirm('Are you sure you want to start the game? This cannot be undone.')) return
  isStarting.value = true
  startError.value = ''
  try {
    const response = await GameService.startGame(gameId)
    game.value = response.data
    await fetchCredentials()
  } catch (error) {
    // the backend explains why, e.g. that the VPN server is not running
    startError.value = error.response?.data?.message || 'Could not start the game.'
    console.error('Failed to start game:', error)
  } finally {
    isStarting.value = false
  }
}

const submitFlag = async () => {
  if (!flagInput.value.trim()) return
  flagMessage.value = ''
  flagError.value = false
  try {
    const res = await GameService.submitFlag(gameId, flagInput.value.trim())
    const data = res.data
    flagMessage.value = data.message
    flagError.value = !data.success
    if (data.success) {
      flagInput.value = ''
      await fetchGame()
      await fetchDefeatLog()
    }
  } catch (e) {
    flagMessage.value = 'Failed to submit flag'
    flagError.value = true
  }
  setTimeout(() => {
    flagMessage.value = ''
  }, 5000)
}

const stopGame = async () => {
  if (!confirm('Are you sure you want to stop the game? This will end the game immediately.'))
    return
  try {
    await GameService.stopGame(gameId)
    await fetchGame()
    await fetchDefeatLog()
  } catch (e) {
    console.error('Failed to stop game:', e)
  }
}

const dismissGame = async () => {
  try {
    await GameService.dismissGame(gameId)
    router.push('/dashboard')
  } catch (e) {
    console.error('Failed to dismiss game:', e)
  }
}

// ─── Helpers (for running view) ─────────────────────────────────────────────

const statusClass = (status) => {
  if (status === 'secured') return 'bg-[#00C853]/10 border-[#00C853]/30 text-[#00C853]'
  if (status === 'defeated') return 'bg-[#DC0B00]/10 border-[#DC0B00]/30 text-[#DC0B00]'
  return 'bg-gray-700/30 border-gray-600 text-gray-400'
}

const rowClass = (status) => {
  if (status === 'secured') return 'bg-[#00C853]/5 border-l-4 border-l-[#00C853]'
  if (status === 'defeated') return 'bg-[#DC0B00]/5 border-l-4 border-l-[#DC0B00]'
  return 'border-l-4 border-l-transparent'
}

// Strip the "_gameN" suffix from team names for display
const displayTeamName = (name) => {
  return name?.split('_game')[0] ?? name
}

let pollInterval = null

onMounted(async () => {
  fetchGame()
  try {
    const res = await GameService.getChallenges()
    challenges.value = res.data
  } catch (e) {}

  pollInterval = setInterval(() => {
    if (isStarted.value && !isFinished.value) {
      fetchGame(true)
    }
  }, 5000)
})

onUnmounted(() => {
  clearInterval(pollInterval)
})
</script>

<template>
  <div class="min-h-screen">
    <UserNavbar />

    <!-- Loading -->
    <div v-if="isLoading" class="max-w-4xl mx-auto px-4 py-16 text-center text-gray-500">
      Loading game...
    </div>

    <!-- Game not found -->
    <div v-else-if="!game" class="max-w-4xl mx-auto px-4 py-16 text-center text-gray-500">
      Game not found.
    </div>

    <div v-else class="max-w-4xl mx-auto px-4 py-8 space-y-8">
      <!-- ── Header (shared) ────────────────────────────────────────────── -->
      <div class="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div class="flex items-center gap-4">
          <button @click="router.back()" class="secondary-button flex items-center gap-2">
            ← Back
          </button>
          <h1 class="text-4xl font-bold text-[#E0E6F0]">{{ game.name }}</h1>
          <span
            :class="[
              'text-xs font-semibold px-2 py-1 rounded-md border',
              isFinished
                ? 'bg-[#9333EA]/10 border-[#9333EA]/30 text-[#9333EA]'
                : isStarted
                  ? 'bg-[#00C853]/10 border-[#00C853]/30 text-[#00C853]'
                  : 'bg-[#FCD34D]/10 border-[#FCD34D]/30 text-[#FCD34D]',
            ]"
          >
            {{ isFinished ? 'Finished' : isStarted ? 'Running' : 'Pending' }}
          </span>
        </div>
        <div class="flex items-center gap-3">
          <button
            v-if="isCreator && isStarted && !isFinished"
            @click="stopGame"
            class="danger-button flex items-center gap-2"
          >
            Stop Game
          </button>
        </div>
      </div>

      <!-- ════════════════════════════════════════════════════════════════ -->
      <!-- ── LOBBY VIEW (game not started) ─────────────────────────────── -->
      <!-- ════════════════════════════════════════════════════════════════ -->
      <template v-if="!isStarted">
        <!-- Teams Overview -->
        <div class="bg-[#1F2937] rounded-2xl overflow-hidden">
          <div class="px-6 py-4 border-b border-gray-700">
            <h2 class="text-2xl font-bold text-[#E0E6F0]">Teams</h2>
          </div>

          <div v-if="teams.length === 0" class="px-6 py-8 text-center text-gray-500">
            No teams configured.
          </div>

          <div v-else class="divide-y divide-gray-800">
            <div v-for="team in teams" :key="team.name" class="px-6 py-5 space-y-3">
              <div class="flex items-center justify-between">
                <h3 class="text-lg font-semibold text-[#E0E6F0]">
                  {{ displayTeamName(team.name) }}
                </h3>
                <span
                  class="text-xs font-semibold px-2 py-1 rounded-md border"
                  :style="{
                    color: difficultyColor(team.challenge),
                    borderColor: difficultyColor(team.challenge) + '4D',
                    backgroundColor: difficultyColor(team.challenge) + '1A',
                  }"
                >
                  {{ team.challenge }} · {{ difficultyLabel(team.challenge) }}
                </span>
              </div>
              <div class="flex flex-wrap gap-2">
                <span
                  v-for="member in team.members"
                  :key="member.username"
                  class="bg-[#0F172A] text-[#E0E6F0] text-xs px-3 py-1 rounded-md border border-gray-700"
                >
                  {{ member.username }}
                </span>
                <span
                  v-if="!team.members || team.members.length === 0"
                  class="text-xs text-gray-600 italic"
                >
                  No players
                </span>
              </div>
            </div>
          </div>
        </div>

        <!-- Start Game Button (creator only) -->
        <div v-if="isCreator" class="flex justify-center pt-4">
          <button
            @click="startGame"
            :disabled="isStarting"
            class="primary-button text-lg px-10 py-3 font-bold"
          >
            {{ isStarting ? 'Starting...' : 'Start Game' }}
          </button>
        </div>
        <p v-if="isCreator && startError" class="text-center text-[#fca5a5] text-sm pt-2">
          {{ startError }}
        </p>
        <div v-else class="text-center text-gray-500 text-sm pt-4">
          Waiting for the game creator to start the game...
        </div>
      </template>

      <!-- ════════════════════════════════════════════════════════════════ -->
      <!-- ── RUNNING VIEW (game started) ──────────────────────────────── -->
      <!-- ════════════════════════════════════════════════════════════════ -->
      <template v-else>
        <!-- ── Winner Banner (game finished) ───────────────────────────── -->
        <div
          v-if="isFinished"
          class="bg-[#1F2937] rounded-2xl overflow-hidden border border-[#9333EA]/30"
        >
          <div class="px-6 py-8 text-center space-y-4">
            <h2 class="text-3xl font-bold text-[#FCD34D]">Game Over</h2>
            <p v-if="winnerTeam" class="text-lg text-[#E0E6F0]">
              <span class="font-bold text-[#00C853]">{{ displayTeamName(winnerTeam) }}</span>
              wins!
            </p>
            <p v-else-if="everyTeamDisqualified" class="text-lg text-[#E0E6F0]">
              <span class="font-bold text-[#DC0B00]">No winner</span>: every team was disqualified
            </p>
            <p v-else class="text-lg text-[#E0E6F0]">
              It's a <span class="font-bold text-[#9333EA]">Draw</span>!
            </p>
            <button @click="dismissGame" class="danger-button mt-4">Dismiss from Dashboard</button>
          </div>
        </div>

        <!-- ── Machine Credentials ────────────────────────────────────── -->
        <div v-if="credentials && !isFinished" class="bg-[#1F2937] rounded-2xl overflow-hidden">
          <div class="px-6 py-4 border-b border-gray-700">
            <h2 class="text-2xl font-bold text-[#E0E6F0]">Your Machine Credentials</h2>
          </div>
          <div class="px-6 py-5">
            <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <span class="text-xs font-semibold text-gray-500 uppercase tracking-wider"
                  >IP Address</span
                >
                <p class="mt-1 font-mono text-[#E0E6F0]">{{ credentials.ipAddress }}</p>
              </div>
              <div>
                <span class="text-xs font-semibold text-gray-500 uppercase tracking-wider"
                  >Root Password</span
                >
                <div class="mt-1 flex items-center gap-2">
                  <code
                    class="bg-[#0F172A] border border-gray-700 rounded-md px-3 py-1.5 font-mono text-[#00C853]"
                    >{{ credentials.rootPassword }}</code
                  >
                  <button @click="copyPassword" class="secondary-button text-xs px-3 py-1.5">
                    {{
                      copyState === 'copied'
                        ? 'Copied!'
                        : copyState === 'failed'
                          ? 'Copy failed, select it manually'
                          : 'Copy'
                    }}
                  </button>
                </div>
              </div>
            </div>
            <p class="mt-3 text-xs text-gray-500">
              Use these credentials to SSH as root into your machine and defend it.
            </p>
          </div>
        </div>

        <!-- ── Flag Submission ──────────────────────────────────────────── -->
        <div v-if="!isFinished" class="bg-[#1F2937] rounded-2xl overflow-hidden">
          <div class="px-6 py-4 border-b border-gray-700">
            <h2 class="text-2xl font-bold text-[#E0E6F0]">Submit Flag</h2>
          </div>
          <div class="px-6 py-5">
            <div v-if="myTeam?.disqualified" class="text-[#DC0B00] text-sm font-semibold">
              Your team has been disqualified for rule violation (-50 pts). You can no longer submit flags.
            </div>
            <div v-else-if="isDefeated" class="text-[#DC0B00] text-sm font-semibold">
              Your team has been defeated. You can no longer submit flags.
            </div>
            <template v-else>
              <div class="flex gap-3">
                <input
                  v-model="flagInput"
                  type="text"
                  placeholder="HAS{...}"
                  @keyup.enter="submitFlag"
                  class="flex-grow bg-[#0F172A] border border-gray-700 rounded-lg px-4 py-3 text-[#E0E6F0] font-mono focus:ring-2 focus:ring-[#00C853] focus:border-transparent outline-none transition-all"
                />
                <button @click="submitFlag" class="primary-button px-6">Submit</button>
              </div>
              <p
                v-if="flagMessage"
                class="mt-3 text-sm"
                :class="flagError ? 'text-[#DC0B00]' : 'text-[#00C853]'"
              >
                {{ flagMessage }}
              </p>
            </template>
          </div>
        </div>

        <!-- ── Leaderboard ────────────────────────────────────────────── -->
        <div class="bg-[#1F2937] rounded-2xl overflow-hidden">
          <div class="px-6 py-4 border-b border-gray-700 flex items-center justify-between">
            <h2 class="text-2xl font-bold text-[#E0E6F0]">Leaderboard</h2>
            <div class="flex items-center gap-4 text-xs text-gray-500">
              <span class="flex items-center gap-1"
                ><span class="w-2 h-2 rounded-full bg-[#00C853] inline-block"></span> Secured</span
              >
              <span class="flex items-center gap-1"
                ><span class="w-2 h-2 rounded-full bg-[#DC0B00] inline-block"></span> Defeated</span
              >
              <span class="flex items-center gap-1"
                ><span class="w-2 h-2 rounded-full bg-[#9333EA] inline-block"></span> Disqualified</span
              >
              <span class="flex items-center gap-1"
                ><span class="w-2 h-2 rounded-full bg-gray-500 inline-block"></span> Active</span
              >
            </div>
          </div>

          <!-- Table Header -->
          <div
            class="grid grid-cols-12 px-6 py-3 bg-[#0F172A] text-xs font-semibold text-gray-500 uppercase tracking-wider"
          >
            <span class="col-span-1">#</span>
            <span class="col-span-3">Team</span>
            <span class="col-span-3">IP Address</span>
            <span class="col-span-2">Challenge</span>
            <span class="col-span-3 text-right">Points</span>
          </div>

          <!-- Rows from real team data -->
          <div
            v-for="(team, idx) in sortedTeams"
            :key="team.name"
            class="grid grid-cols-12 items-center px-6 py-4 border-b border-gray-800 transition-colors"
            :class="[
              idx % 2 === 0 ? 'bg-[#0F172A]/40' : '',
              // a disqualified team is also marked defeated, so check it first
              team.disqualified
                ? 'border-l-4 border-l-[#9333EA] opacity-60'
                : team.defeated
                  ? 'border-l-4 border-l-[#DC0B00] opacity-60'
                  : 'border-l-4 border-l-transparent',
            ]"
          >
            <span
              :class="[
                'col-span-1 font-bold text-lg',
                idx === 0 && !team.defeated ? 'text-[#FCD34D]' : 'text-gray-500',
              ]"
            >
              {{ idx + 1 }}
            </span>
            <span class="col-span-3 font-semibold text-[#E0E6F0] flex items-center gap-2">
              {{ displayTeamName(team.name) }}
              <span
                v-if="team.disqualified"
                class="text-xs px-2 py-0.5 rounded-md bg-[#9333EA]/10 border border-[#9333EA]/30 text-[#9333EA]"
                >Disqualified</span
              >
              <span
                v-else-if="team.defeated"
                class="text-xs px-2 py-0.5 rounded-md bg-[#DC0B00]/10 border border-[#DC0B00]/30 text-[#DC0B00]"
                >Defeated</span
              >
            </span>
            <span
              :class="[
                'col-span-3 font-mono text-sm',
                team.name === myTeam?.name ? 'text-[#E0E6F0]' : 'text-gray-400',
              ]"
              >{{ team.ipAddress || '—' }}</span
            >
            <span
              class="col-span-2 text-sm font-semibold"
              :style="{ color: difficultyColor(team.challenge) }"
              >{{ team.challenge }}</span
            >
            <span
              :class="[
                'col-span-3 text-right font-bold text-base',
                idx === 0 && !team.defeated ? 'text-[#FCD34D]' : 'text-[#E0E6F0]',
              ]"
            >
              {{ team.score || 0 }} pts
            </span>
          </div>

          <div v-if="teams.length === 0" class="px-6 py-8 text-center text-gray-500">
            No teams in this game.
          </div>
        </div>

        <!-- ── Defeat Log ──────────────────────────────────────────────── -->
        <div class="bg-[#1F2937] rounded-2xl overflow-hidden">
          <div class="px-6 py-4 border-b border-gray-700">
            <h2 class="text-2xl font-bold text-[#E0E6F0]">Defeat Log</h2>
          </div>
          <div v-if="defeatLog.length === 0 && disqualifiedTeams.length === 0" class="px-6 py-8 text-center text-gray-500 text-sm">
            No captures yet.
          </div>
          <div v-else class="divide-y divide-gray-800">
            <div
              v-for="team in disqualifiedTeams"
              :key="'dq-' + team.name"
              class="px-6 py-4 flex items-center justify-between"
            >
              <div class="text-sm text-[#E0E6F0]">
                <span class="text-[#9333EA] font-semibold">{{
                  displayTeamName(team.name)
                }}</span>
                <span class="text-gray-500"> was </span>
                <span class="text-[#9333EA] font-semibold">disqualified</span>
                <span class="text-gray-500"> for rule violation</span>
              </div>
              <div class="flex items-center gap-3">
                <span class="text-[#DC0B00] font-bold text-sm">-50 pts</span>
              </div>
            </div>
            <div
              v-for="entry in defeatLog"
              :key="entry.id"
              class="px-6 py-4 flex items-center justify-between"
            >
              <div class="text-sm text-[#E0E6F0]">
                <span class="text-[#00C853] font-semibold">{{
                  displayTeamName(entry.attackingTeam)
                }}</span>
                <span class="text-gray-500"> captured </span>
                <span class="text-[#DC0B00] font-semibold">{{
                  displayTeamName(entry.defeatedTeam)
                }}</span>
              </div>
              <div class="flex items-center gap-3">
                <span class="text-[#FCD34D] font-bold text-sm">+{{ entry.pointsAwarded }} pts</span>
                <span class="text-xs text-gray-600">{{
                  new Date(entry.submittedAt).toLocaleTimeString()
                }}</span>
              </div>
            </div>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped></style>
