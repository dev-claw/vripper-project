package me.vripper.gui.fx

import javafx.beans.value.ObservableValue
import javafx.event.EventTarget
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.input.KeyCombination

fun EventTarget.menubar(op: MenuBar.() -> Unit = {}): MenuBar = attachTo(this, MenuBar(), op)

fun MenuBar.menu(name: String, op: Menu.() -> Unit = {}): Menu {
    val menu = Menu(name)
    menus.add(menu)
    op(menu)
    return menu
}

fun Menu.menu(name: String, op: Menu.() -> Unit = {}): Menu {
    val submenu = Menu(name)
    items.add(submenu)
    op(submenu)
    return submenu
}

fun Menu.item(
    name: String,
    keyCombination: KeyCombination? = null,
    graphic: Node? = null,
    op: MenuItem.() -> Unit = {},
): MenuItem {
    val menuItem = MenuItem(name)
    if (keyCombination != null) menuItem.accelerator = keyCombination
    if (graphic != null) menuItem.graphic = graphic
    items.add(menuItem)
    op(menuItem)
    return menuItem
}

fun Menu.separator(): SeparatorMenuItem {
    val separator = SeparatorMenuItem()
    items.add(separator)
    return separator
}

fun Menu.radiomenuitem(
    name: String,
    toggleGroup: ToggleGroup? = null,
    keyCombination: KeyCombination? = null,
    op: RadioMenuItem.() -> Unit = {},
): RadioMenuItem {
    val menuItem = RadioMenuItem(name)
    if (toggleGroup != null) menuItem.toggleGroup = toggleGroup
    if (keyCombination != null) menuItem.accelerator = keyCombination
    items.add(menuItem)
    op(menuItem)
    return menuItem
}

fun Menu.checkmenuitem(
    name: String,
    keyCombination: KeyCombination? = null,
    selectedProperty: ObservableValue<Boolean>? = null,
    op: CheckMenuItem.() -> Unit = {},
): CheckMenuItem {
    val menuItem = CheckMenuItem(name)
    if (keyCombination != null) menuItem.accelerator = keyCombination
    if (selectedProperty != null) menuItem.bind(selectedProperty)
    items.add(menuItem)
    op(menuItem)
    return menuItem
}
