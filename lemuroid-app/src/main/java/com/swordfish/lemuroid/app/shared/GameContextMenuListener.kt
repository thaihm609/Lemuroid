package com.swordfish.lemuroid.app.shared

import android.view.ContextMenu
import android.view.View
import android.widget.TextView
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.savetransfer.SaveTransferActivity
import com.swordfish.lemuroid.lib.library.db.entity.Game

class GameContextMenuListener(
    private val gameInteractor: GameInteractor,
    private val game: Game,
) : View.OnCreateContextMenuListener {
    override fun onCreateContextMenu(
        menu: ContextMenu,
        v: View,
        menuInfo: ContextMenu.ContextMenuInfo?,
    ) {
        // The whole name, which the game's card cuts (and the file name when it differs).
        val header =
            TextView(v.context).apply {
                val padding = (16 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding / 2)
                textSize = 18f
                text =
                    if (game.fileName != game.displayName()) {
                        "${game.displayName()}\n${game.fileName}"
                    } else {
                        game.displayName()
                    }
            }
        menu.setHeaderView(header)

        menu.add(R.string.game_context_menu_resume).setOnMenuItemClickListener {
            gameInteractor.onGamePlay(game)
            true
        }

        menu.add(R.string.game_context_menu_restart).setOnMenuItemClickListener {
            gameInteractor.onGameRestart(game)
            true
        }

        if (game.isFavorite) {
            menu.add(R.string.game_context_menu_remove_from_favorites).setOnMenuItemClickListener {
                gameInteractor.onFavoriteToggle(game, false)
                true
            }
        } else {
            menu.add(R.string.game_context_menu_add_to_favorites).setOnMenuItemClickListener {
                gameInteractor.onFavoriteToggle(game, true)
                true
            }
        }

        menu.add(R.string.save_transfer_menu).setOnMenuItemClickListener {
            SaveTransferActivity.start(v.context, game)
            true
        }

        if (gameInteractor.supportShortcuts()) {
            menu.add(R.string.game_context_menu_create_shortcut).setOnMenuItemClickListener {
                gameInteractor.onCreateShortcut(game)
                true
            }
        }
    }
}
