// Only a sort hint: metadata, not this list, determines what can be selected.
export const priority = new Map(
  `dashboard home-4 apps-2 layout-grid user-3 team admin contacts-book-2 shield-user key-2
   lock-2 settings-3 tools notification-3 mail-send message-3 chat-3 customer-service-2 calendar-check time
   history file-list-3 file-text folder-open folder-settings archive-stack hard-drive-3 cloud server database-2
   bar-chart-box line-chart pie-chart-2 presentation store-2 shopping-bag-3 wallet-3 bank bill funds
   global compass-3 map-pin links code-s-slash terminal-box git-branch bug download-2 upload-2`
    .split(/\s+/)
    .map((base, index) => [base, index])
)
