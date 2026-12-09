describe('Game Detail Page', () => {
  const pendingGame = {
    id: 1,
    name: 'Test Game',
    startedAt: null,
    createdBy: 'testuser',
    teams: [
      {
        name: 'Alpha_game1',
        challenge: 'web-easy',
        score: 0,
        defeated: false,
        members: [{ username: 'testuser' }, { username: 'alice' }],
      },
      {
        name: 'Beta_game1',
        challenge: 'crypto-medium',
        score: 0,
        defeated: false,
        members: [{ username: 'bob' }],
      },
    ],
  }

  const runningGame = {
    id: 1,
    name: 'Live Game',
    startedAt: '2025-01-01T12:00:00',
    createdBy: 'testuser',
    teams: [
      {
        name: 'Alpha_game1',
        challenge: 'web-easy',
        score: 150,
        defeated: false,
        ipAddress: '10.8.19.2',
        members: [{ username: 'testuser' }, { username: 'alice' }],
      },
      {
        name: 'Beta_game1',
        challenge: 'crypto-medium',
        score: 75,
        defeated: false,
        ipAddress: '10.8.19.3',
        members: [{ username: 'bob' }],
      },
    ],
  }

  function stubGameAPIs(game) {
    cy.intercept('GET', `/api/games/${game.id}`, {
      statusCode: 200,
      body: game,
    }).as('getGame')

    cy.intercept('GET', '/api/games/challenges', {
      statusCode: 200,
      body: [
        { name: 'web-easy', difficulty: 1 },
        { name: 'crypto-medium', difficulty: 2 },
        { name: 'pwn-hard', difficulty: 3 },
      ],
    }).as('getChallenges')

    cy.intercept('GET', `/api/games/${game.id}/defeat-log`, {
      statusCode: 200,
      body: [],
    }).as('getDefeatLog')

    cy.intercept('GET', '/api/user/me', {
      statusCode: 200,
      body: { username: 'testuser', points: 100, vpnIp: '10.8.19.2' },
    }).as('getMe')
  }

  // ── Lobby View (Pending Game) ──────────────────────────────────────────

  describe('Lobby View (Pending Game)', () => {
    beforeEach(() => {
      cy.login('testuser')
      stubGameAPIs(pendingGame)
      cy.visit('/game/1')
      cy.wait('@getGame')
    })

    it('displays the game name and Pending status', () => {
      cy.contains('h1', 'Test Game')
      cy.contains('Pending')
    })

    it('shows the Back button', () => {
      cy.contains('button', '← Back')
    })

    it('displays teams with members', () => {
      cy.contains('h2', 'Teams')
      cy.contains('Alpha')
      cy.contains('testuser')
      cy.contains('alice')
      cy.contains('Beta')
      cy.contains('bob')
    })

    it('shows challenge names with difficulty', () => {
      cy.contains('web-easy')
      cy.contains('Easy')
      cy.contains('crypto-medium')
      cy.contains('Medium')
    })

    it('shows Start Game button for the creator', () => {
      cy.contains('button', 'Start Game').should('be.visible')
    })

    it('does not show Start Game button for non-creators', () => {
      const otherUserGame = {
        ...pendingGame,
        createdBy: 'someone_else',
      }
      cy.intercept('GET', '/api/games/1', {
        statusCode: 200,
        body: otherUserGame,
      }).as('getGameOther')

      cy.visit('/game/1')
      cy.wait('@getGameOther')

      cy.contains('Waiting for the game creator to start the game')
      cy.contains('button', 'Start Game').should('not.exist')
    })

    it('shows why the start failed, e.g. the VPN server is down', () => {
      cy.intercept('POST', '/api/games/1/start', {
        statusCode: 503,
        body: { status: 503, message: 'The VPN server is not running, so the game cannot start. Try again shortly.' },
      }).as('startGame')
      cy.on('window:confirm', () => true)

      cy.contains('button', 'Start Game').click()
      cy.wait('@startGame')

      cy.contains('The VPN server is not running')
      cy.contains('button', 'Start Game').should('be.visible')
    })

  })

  // ── Running View ───────────────────────────────────────────────────────

  describe('Running View', () => {
    beforeEach(() => {
      cy.login('testuser')
      stubGameAPIs(runningGame)
      cy.visit('/game/1')
      cy.wait('@getGame')
    })

    it('displays Running status', () => {
      cy.contains('h1', 'Live Game')
      cy.contains('Running')
    })


    it('displays the flag submission form', () => {
      cy.contains('h2', 'Submit Flag')
      cy.get('input[placeholder="HAS{...}"]').should('be.visible')
      cy.contains('button', 'Submit')
    })

    it('displays the leaderboard with teams sorted by score', () => {
      cy.contains('h2', 'Leaderboard')
      // Alpha has 150 pts, Beta has 75 pts — Alpha should be first
      cy.get('.grid.grid-cols-12').eq(1).within(() => {
        cy.contains('Alpha')
        cy.contains('150 pts')
      })
    })

    it('displays IP addresses in leaderboard', () => {
      cy.contains('10.8.19.2')
      cy.contains('10.8.19.3')
    })

    it('displays the defeat log section', () => {
      cy.contains('h2', 'Defeat Log')
      cy.contains('No captures yet.')
    })

    it('shows defeat log entries when present', () => {
      cy.intercept('GET', '/api/games/1/defeat-log', {
        statusCode: 200,
        body: [
          {
            id: 1,
            attackingTeam: 'Alpha_game1',
            defeatedTeam: 'Beta_game1',
            pointsAwarded: 100,
            submittedAt: '2025-01-01T12:30:00',
          },
        ],
      }).as('getDefeatLogWithEntries')

      cy.visit('/game/1')
      cy.wait('@getDefeatLogWithEntries')

      cy.contains('Alpha')
      cy.contains('captured')
      cy.contains('Beta')
      cy.contains('+100 pts')
    })

    // ── Flag Submission ────────────────────────────────────────────────

    it('submits a valid flag successfully', () => {
      cy.intercept('POST', '/api/games/1/submit-flag', {
        statusCode: 200,
        body: { success: true, message: 'Flag accepted! +50 points' },
      }).as('submitFlag')

      cy.get('input[placeholder="HAS{...}"]').type('HAS{test_flag_123}', {
        parseSpecialCharSequences: false,
      })
      cy.contains('button', 'Submit').click()

      cy.wait('@submitFlag')
      cy.contains('Flag accepted! +50 points')
    })

    it('shows error for invalid flag', () => {
      cy.intercept('POST', '/api/games/1/submit-flag', {
        statusCode: 200,
        body: { success: false, message: 'Invalid flag' },
      }).as('submitFlagInvalid')

      cy.get('input[placeholder="HAS{...}"]').type('HAS{wrong}', {
        parseSpecialCharSequences: false,
      })
      cy.contains('button', 'Submit').click()

      cy.wait('@submitFlagInvalid')
      cy.contains('Invalid flag')
    })

    it('clears input after successful flag submission', () => {
      cy.intercept('POST', '/api/games/1/submit-flag', {
        statusCode: 200,
        body: { success: true, message: 'Flag accepted!' },
      }).as('submitFlag')

      cy.get('input[placeholder="HAS{...}"]').type('HAS{flag}', {
        parseSpecialCharSequences: false,
      })
      cy.contains('button', 'Submit').click()
      cy.wait('@submitFlag')

      cy.get('input[placeholder="HAS{...}"]').should('have.value', '')
    })

    it('does not submit empty flag', () => {
      cy.intercept('POST', '/api/games/1/submit-flag', {
        statusCode: 200,
        body: { success: true, message: 'should never be called' },
      }).as('submitFlag')

      cy.get('input[placeholder="HAS{...}"]').should('have.value', '')
      cy.contains('button', 'Submit').click()

      // the alias has to exist for this to assert anything: cy.get on an
      // unregistered alias throws instead of failing the assertion
      cy.get('@submitFlag.all').should('have.length', 0)
    })

    it('submits flag on Enter key', () => {
      cy.intercept('POST', '/api/games/1/submit-flag', {
        statusCode: 200,
        body: { success: true, message: 'Flag accepted!' },
      }).as('submitFlagEnter')

      cy.get('input[placeholder="HAS{...}"]').type('HAS{enter_flag}', {
        parseSpecialCharSequences: false,
      })
      cy.get('input[placeholder="HAS{...}"]').type('{enter}')
      cy.wait('@submitFlagEnter')
    })

    it('shows defeated state when team is defeated', () => {
      const defeatedGame = {
        ...runningGame,
        teams: runningGame.teams.map((t) =>
          t.name === 'Alpha_game1' ? { ...t, defeated: true } : t,
        ),
      }

      cy.intercept('GET', '/api/games/1', {
        statusCode: 200,
        body: defeatedGame,
      }).as('getDefeatedGame')

      cy.visit('/game/1')
      cy.wait('@getDefeatedGame')

      cy.contains('Your team has been defeated')
      cy.get('input[placeholder="HAS{...}"]').should('not.exist')
    })
  })

  // ── Game Not Found ─────────────────────────────────────────────────────

  describe('Team status badges', () => {
    it('shows Disqualified, not Defeated, for a disqualified team', () => {
      const game = {
        ...runningGame,
        teams: [
          runningGame.teams[0],
          { ...runningGame.teams[1], defeated: true, disqualified: true },
        ],
      }
      cy.login('testuser')
      stubGameAPIs(game)
      cy.visit('/game/1')
      cy.wait('@getGame')

      cy.contains('Beta').parent().within(() => {
        cy.contains('Disqualified')
        cy.contains('Defeated').should('not.exist')
      })
    })

    it('shows Defeated for a team whose flag was captured', () => {
      const game = {
        ...runningGame,
        teams: [runningGame.teams[0], { ...runningGame.teams[1], defeated: true, disqualified: false }],
      }
      cy.login('testuser')
      stubGameAPIs(game)
      cy.visit('/game/1')
      cy.wait('@getGame')

      cy.contains('Beta').parent().within(() => {
        cy.contains('Defeated')
        cy.contains('Disqualified').should('not.exist')
      })
    })
  })

  describe('Game over banner', () => {
    const finishedGame = { ...runningGame, finishedAt: '2025-01-01T13:00:00', winnerTeam: null }

    it('says No winner, not Draw, when every team was disqualified', () => {
      const game = {
        ...finishedGame,
        teams: [{ ...runningGame.teams[0], defeated: true, disqualified: true }],
      }
      cy.login('testuser')
      stubGameAPIs(game)
      cy.visit('/game/1')
      cy.wait('@getGame')

      cy.contains('Game Over')
      cy.contains('No winner')
      cy.contains('every team was disqualified')
      cy.contains('Draw').should('not.exist')
    })

    it('still says Draw when the game was stopped on a tie', () => {
      const game = {
        ...finishedGame,
        teams: [
          { ...runningGame.teams[0], score: 100 },
          { ...runningGame.teams[1], score: 100 },
        ],
      }
      cy.login('testuser')
      stubGameAPIs(game)
      cy.visit('/game/1')
      cy.wait('@getGame')

      cy.contains('Game Over')
      cy.contains('Draw')
      cy.contains('No winner').should('not.exist')
    })
  })

  describe('Copy root password', () => {
    const password = 'Qy7idcZAD5aUBaiPhGHOp05H'

    // onBeforeLoad prepares the window before the app starts
    const visitRunningGame = (onBeforeLoad) => {
      cy.login('testuser')
      stubGameAPIs(runningGame)
      cy.intercept('GET', '/api/games/1/credentials', {
        statusCode: 200,
        body: { rootPassword: password, ipAddress: '10.200.1.2' },
      }).as('getCredentials')
      cy.visit('/game/1', { onBeforeLoad })
      cy.wait('@getCredentials')
    }

    it('copies with the clipboard API where it exists (HTTPS, localhost)', () => {
      visitRunningGame((win) => {
        cy.stub(win.navigator.clipboard, 'writeText').resolves().as('writeText')
      })

      cy.contains('button', 'Copy').click()

      cy.get('@writeText').should('have.been.calledWith', password)
      cy.contains('button', 'Copied!')
    })

    it('falls back to execCommand over plain HTTP, where navigator.clipboard is missing', () => {
      visitRunningGame((win) => {
        Object.defineProperty(win.navigator, 'clipboard', { value: undefined, configurable: true })
        cy.stub(win.document, 'execCommand').returns(true).as('execCommand')
      })

      cy.contains('button', 'Copy').click()

      cy.get('@execCommand').should('have.been.calledWith', 'copy')
      cy.contains('button', 'Copied!')
    })

    it('says so when copying is not possible at all', () => {
      visitRunningGame((win) => {
        Object.defineProperty(win.navigator, 'clipboard', { value: undefined, configurable: true })
        cy.stub(win.document, 'execCommand').returns(false)
      })

      cy.contains('button', 'Copy').click()

      cy.contains('button', 'Copy failed, select it manually')
    })
  })

  describe('Game Not Found', () => {
    it('shows "Game not found" for invalid game ID', () => {
      cy.login('testuser')
      cy.intercept('GET', '/api/games/999', {
        statusCode: 404,
        body: {},
      }).as('getGameNotFound')

      cy.intercept('GET', '/api/games/challenges', {
        statusCode: 200,
        body: [],
      }).as('getChallenges')

      cy.intercept('GET', '/api/user/me', {
        statusCode: 200,
        body: { username: 'testuser', points: 0, vpnIp: '10.8.19.2' },
      }).as('getMe')

      cy.visit('/game/999')
      cy.wait('@getGameNotFound')
      cy.contains('Game not found')
    })
  })
})
