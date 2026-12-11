package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryType
import com.example.ui.SalesUiState
import com.example.ui.theme.ExpenseRed
import com.example.ui.theme.ProfitGreen
import com.example.util.ReportExportManager

@Composable
fun CategoriesManagerScreen(
    uiState: SalesUiState,
    onAddCategory: (String, CategoryType, String, Double, Boolean, Boolean, Boolean) -> Unit,
    onUpdateCategory: (CategoryEntity) -> Unit,
    onDeleteCategory: (Int, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }

    val salesCategories = uiState.activeCategories.filter { it.categoryType == CategoryType.SALES.name }
    val expenseCategories = uiState.activeCategories.filter { it.categoryType == CategoryType.EXPENSE.name }
    val capitalCategories = uiState.activeCategories.filter { it.categoryType == CategoryType.CAPITAL.name }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("categories_manager_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Card
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Pengurusan Kategori & Hubungkait Tunai",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tetapkan kategori Jualan (CASH, QR) serta Kos/Gaji (AIS, GAS, GAJI YAH, GAJI MIZI, BELIAN) dan pilih sama ada kos tersebut ditolak daripada kutipan jualan Cash hari itu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { showAddDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_category_button")
                    ) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = "Tambah")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Tambah Kategori / Pekerja Baru")
                    }
                }
            }
        }

        // Section 1: Kategori Jualan (Masuk)
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PointOfSale,
                    contentDescription = "Jualan",
                    tint = ProfitGreen,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Kategori Jualan Masuk (${salesCategories.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        items(salesCategories, key = { it.id }) { cat ->
            CategoryItemRowCard(
                category = cat,
                onEdit = { editingCategory = cat },
                onDelete = { onDeleteCategory(cat.id, cat.name) }
            )
        }

        // Section 2: Kategori Kos, Belian & Gaji Pekerja (Keluar)
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Groups,
                    contentDescription = "Kos & Gaji",
                    tint = ExpenseRed,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Kategori Kos, Bahan & Gaji Pekerja (${expenseCategories.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        items(expenseCategories, key = { it.id }) { cat ->
            CategoryItemRowCard(
                category = cat,
                onEdit = { editingCategory = cat },
                onDelete = { onDeleteCategory(cat.id, cat.name) }
            )
        }

        // Section 3: Kategori Modal (Kiraan Closing Mingguan / Bulanan Sahaja)
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AccountBalance,
                    contentDescription = "Modal Closing",
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Kategori Modal — Closing Mingguan/Bulanan (${capitalCategories.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        items(capitalCategories, key = { it.id }) { cat ->
            CategoryItemRowCard(
                category = cat,
                onEdit = { editingCategory = cat },
                onDelete = { onDeleteCategory(cat.id, cat.name) }
            )
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showAddDialog) {
        CategoryFormDialog(
            initialCategory = null,
            onDismiss = { showAddDialog = false },
            onSave = { name, type, subGroup, defaultAmt, paidCash, overhead, belianGoods ->
                showAddDialog = false
                onAddCategory(name, type, subGroup, defaultAmt, paidCash, overhead, belianGoods)
            }
        )
    }

    editingCategory?.let { target ->
        CategoryFormDialog(
            initialCategory = target,
            onDismiss = { editingCategory = null },
            onSave = { name, type, subGroup, defaultAmt, paidCash, overhead, belianGoods ->
                editingCategory = null
                val effectiveOverhead = type == CategoryType.EXPENSE && overhead
                val effectiveBelianGoods = type == CategoryType.EXPENSE && !effectiveOverhead && belianGoods
                onUpdateCategory(
                    target.copy(
                        name = name.trim().uppercase(),
                        categoryType = type.name,
                        subGroup = subGroup.trim().uppercase(),
                        defaultAmount = defaultAmt,
                        isPaidFromCash = if (type == CategoryType.EXPENSE || type == CategoryType.CAPITAL) paidCash else false,
                        isOverhead = effectiveOverhead,
                        isBelianGoods = effectiveBelianGoods
                    )
                )
            }
        )
    }
}

@Composable
private fun CategoryItemRowCard(
    category: CategoryEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isSales = category.categoryType == CategoryType.SALES.name
    val isCapital = category.categoryType == CategoryType.CAPITAL.name
    val accent = when {
        isSales -> ProfitGreen
        isCapital -> MaterialTheme.colorScheme.tertiary
        else -> ExpenseRed
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = category.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = accent.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = category.subGroup,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    if (category.isBelianGoods && category.categoryType == CategoryType.EXPENSE.name && !category.isOverhead) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Belian (Runcit)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                val linkText = when {
                    isSales && category.name.equals("CASH", ignoreCase = true) ->
                        "💵 Input = Baki Cash Di Tangan (Auto tambah kos guna Cash)"
                    isSales ->
                        "📲 Jualan Tanpa Tunai (QR / Bank)"
                    isCapital ->
                        "💼 Modal Perniagaan (Tidak dikira Jualan/Untung Harian — Ditolak di Closing Mingguan/Bulanan)"
                    category.isPaidFromCash ->
                        "🔗 Hubungkait Cash Aktif: Dibayar guna duit jualan Cash hari itu"
                    else ->
                        "🏦 Dibayar guna Bank / Modal Luar (Tidak ubah baki laci tunai)"
                }
                Text(
                    text = linkText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (category.defaultAmount > 0) {
                    Text(
                        text = "Nilai Lalai Harian: ${ReportExportManager.formatCurrency(category.defaultAmount)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Row {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("edit_category_${category.name}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Sunting ${category.name}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_category_${category.name}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Padam ${category.name}",
                        tint = ExpenseRed
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryFormDialog(
    initialCategory: CategoryEntity?,
    onDismiss: () -> Unit,
    onSave: (String, CategoryType, String, Double, Boolean, Boolean, Boolean) -> Unit
) {
    var name by remember { mutableStateOf(initialCategory?.name ?: "") }
    var selectedType by remember {
        mutableStateOf(
            when (initialCategory?.categoryType) {
                CategoryType.SALES.name -> CategoryType.SALES
                CategoryType.CAPITAL.name -> CategoryType.CAPITAL
                else -> CategoryType.EXPENSE
            }
        )
    }
    var subGroup by remember { mutableStateOf(initialCategory?.subGroup ?: "GAJI") }
    var isPaidFromCash by remember { mutableStateOf(initialCategory?.isPaidFromCash ?: true) }
    var isOverhead by remember { mutableStateOf(initialCategory?.isOverhead ?: false) }
    var isBelianGoods by remember { mutableStateOf(initialCategory?.isBelianGoods ?: false) }
    var defaultAmountText by remember {
        mutableStateOf(
            if ((initialCategory?.defaultAmount ?: 0.0) > 0.0) {
                ReportExportManager.formatNumberClean(initialCategory!!.defaultAmount)
            } else {
                "0"
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initialCategory == null) "Tambah Kategori / Pekerja" else "Kemaskini Kategori",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama Kategori (cth: MODAL / GAJI ALI / GRAB)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("category_name_input")
                )

                Text("Jenis Aliran Kewangan:", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedType == CategoryType.SALES,
                        onClick = {
                            selectedType = CategoryType.SALES
                            subGroup = "JUALAN"
                            isOverhead = false
                            isBelianGoods = false
                        },
                        label = { Text("Jualan (+)") }
                    )
                    FilterChip(
                        selected = selectedType == CategoryType.EXPENSE,
                        onClick = {
                            selectedType = CategoryType.EXPENSE
                            subGroup = "GAJI"
                            if (initialCategory == null) {
                                isPaidFromCash = true
                            }
                        },
                        label = { Text("Kos / Gaji (-)") }
                    )
                    FilterChip(
                        selected = selectedType == CategoryType.CAPITAL,
                        onClick = {
                            selectedType = CategoryType.CAPITAL
                            subGroup = "STOK & BELIAN"
                            isOverhead = false
                            isBelianGoods = false
                            if (initialCategory == null) {
                                isPaidFromCash = false
                            }
                        },
                        label = { Text("Modal (Closing)") }
                    )
                }

                if (selectedType == CategoryType.CAPITAL) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "💼 Kategori Modal tidak akan dikira dalam Jualan atau Untung Harian. Ia hanya akan ditolak semasa kiraan PnL Closing Mingguan & Bulanan.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (selectedType == CategoryType.EXPENSE || selectedType == CategoryType.CAPITAL) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "🔗 Hubungkait dengan Kutipan Cash",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Nilai lalai untuk hari yang belum ada rekod. Setiap hari masih boleh ditukar pada lencana di Rekod Harian.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isPaidFromCash,
                                onCheckedChange = { isPaidFromCash = it }
                            )
                        }
                    }
                }

                if (selectedType == CategoryType.EXPENSE) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Overhead (kos tetap bulanan)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Tandakan untuk gaji mingguan/bulanan, sewa, bil utiliti atau pembungkusan.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isOverhead,
                                onCheckedChange = { checked ->
                                    isOverhead = checked
                                    if (checked) isBelianGoods = false
                                },
                                modifier = Modifier.testTag("category_overhead_switch")
                            )
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Kategori Belian (barang runcit)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Dipaparkan di baris Belian (barang runcit harian/mingguan) dalam Sheet & Tutup Buku. Maksimum satu kategori aktif.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isBelianGoods,
                                onCheckedChange = { checked ->
                                    isBelianGoods = checked
                                    if (checked) isOverhead = false
                                },
                                modifier = Modifier.testTag("category_belian_goods_switch")
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = subGroup,
                    onValueChange = { subGroup = it },
                    label = { Text("Kumpulan (cth: GAJI PEKERJA / BAHAN MENTAH)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = defaultAmountText,
                    onValueChange = { defaultAmountText = it },
                    label = { Text("Nilai Lalai Harian RM (cth: 50 untuk Gaji)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            name,
                            selectedType,
                            subGroup,
                            defaultAmountText.toDoubleOrNull() ?: 0.0,
                            isPaidFromCash,
                            isOverhead,
                            isBelianGoods
                        )
                    }
                },
                modifier = Modifier.testTag("save_category_dialog_button")
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}
