bump: minor

### Added
- Thick Vapor slowly turns exposed cobblestone and stone bricks mossy, including their slabs, stairs, walls and Layered Blocks layers. Shape, facing, water and layer height stay as they were.
- Thick Smoke slowly cracks exposed stone, deepslate, nether and polished blackstone bricks and deepslate tiles, and their layers.
- Each change uses up 33 units of the material. A cell changes one block about every 20 minutes, player-built blocks included. Override `vapor_moss` or `smoke_cracks` with `{"enabled":false}` to turn either off.
- Datapacks: `also_convert` lets one `atmosphere_to_block` rule hold several block pairs, and skips pairs marked `"required": false` when a block is missing.
